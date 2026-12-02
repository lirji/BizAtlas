"""Verify every MVP HTTP operation against OpenAPI and reassemble the seed from live MySQL."""
import http.cookiejar
import json
import os
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

from jsonschema import Draft202012Validator

ROOT = Path(__file__).resolve().parents[1]
DESIGN = ROOT / "docs/technical-design"
sys.path.insert(0, str(DESIGN / "verification"))
from probe_mysql import MysqlProbe, read, reconstruct, verify_packages  # noqa: E402
from verify_knowledge import load_seed, release_plans, validators  # noqa: E402

ENVFILE = ROOT / ".runtime/local.env"
EXPECTED = read(DESIGN / "openapi.draft.json")
PROFILE = os.environ.get("BIZATLAS_PROFILE", "daily")
VERIFY_PORTS = {"daily": 18701, "dev": 18711, "acceptance": 18712}
ORIGIN = os.environ.get("BIZATLAS_VERIFY_ORIGIN", f"http://127.0.0.1:{VERIFY_PORTS[PROFILE]}")
SPEC = "/api/v1"


class LocalMysql(MysqlProbe):
    """Read the current project Compose service without forwarding its credentials."""

    def __init__(self, compose_project=None):
        default_project = "bizatlas-local" if PROFILE == "daily" else f"bizatlas-{PROFILE}"
        self.compose_project = compose_project or os.environ.get("COMPOSE_PROJECT_NAME", default_project)
        configured = (line.partition("=") for line in ENVFILE.read_text().splitlines())
        daily_db = next((value for key, _, value in configured if key == "BIZATLAS_DB_NAME"), "bizatlas")
        self.database = os.environ.get("BIZATLAS_VERIFY_DB_NAME",
                                       daily_db if PROFILE == "daily" and not compose_project else "bizatlas")

    def query(self, sql):
        command = ["docker", "compose", "--env-file", str(ENVFILE), "-p", self.compose_project]
        command += ["exec", "-T", "mysql", "sh", "-c",
                   'MYSQL_PWD="$MYSQL_PASSWORD" exec mysql -u"$MYSQL_USER" --batch --raw --skip-column-names '
                   '--default-character-set=utf8mb4 "$1"', "sh", self.database]
        return subprocess.run(command, cwd=ROOT, input=sql, check=True, capture_output=True, text=True).stdout.strip()


def verify_mysql():
    db = LocalMysql()
    actual_cards, actual_edges, actual_endpoints = reconstruct(db, seed_only=True)
    plan = release_plans()[-1]
    batches = [read(ROOT / "knowledge-data" / folder / "batch.json") for folder in plan["batches"]]
    cards = {}
    edges = {}
    endpoints = {}
    key = lambda value: f"{value['id']}@{value['version']}"
    for batch in batches:
        local = {card["id"]: key(card) for card in batch["cards"]}
        cards.update((key(card), card) for card in batch["cards"])
        for edge in batch["relations"]:
            edges[key(edge)] = edge
            endpoints[key(edge)] = tuple(local[v[6:]] if v.startswith("local:") else v
                                         for v in (edge["source"], edge["target"]))
    assert actual_cards == cards, "Persisted cards differ from original input"
    assert actual_edges == edges and actual_endpoints == endpoints, "Persisted relations or exact endpoints differ"
    sources = dict(db.rows("SELECT JSON_ARRAY(source_key,metadata) FROM source_record"))
    assert sources == read(ROOT / "knowledge-data" / plan["sources"])
    raw_batches = db.rows("SELECT JSON_ARRAY(payload) FROM collection_version WHERE collection_key LIKE 'seed.raw.%'")
    assert {b["batchId"]: b for b, in raw_batches} == {b["batchId"]: b for b in batches}
    assert db.query("SELECT COUNT(*) FROM release_head WHERE channel='FORMAL'") == "0"
    assert db.query("SELECT COUNT(*) FROM release_head WHERE channel='EXPLORE'") == "1"
    assert db.query("SELECT COUNT(*) FROM knowledge_version v JOIN knowledge_item k ON k.id=v.item_id WHERE v.state='DRAFT' AND k.stable_id NOT LIKE 'editor.%'") == str(len(cards))
    assert db.query("SELECT GROUP_CONCAT(sequence_no ORDER BY sequence_no) FROM release_manifest WHERE channel='EXPLORE' AND sequence_no<1000000000") == ",".join(
        str(p["sequence"]) for p in release_plans()
    )
    assert db.query("SELECT COUNT(*) FROM release_card r JOIN release_manifest m ON m.id=r.manifest_id WHERE sequence_no=1") == "62"
    assert db.query("SELECT COUNT(*) FROM release_relation r JOIN release_manifest m ON m.id=r.manifest_id WHERE sequence_no=1") == "68"
    if plan["sequence"] >= 5:
        frozen = db.rows("SELECT JSON_ARRAY(m.sequence_no,COUNT(*)) FROM release_manifest m "
                         "JOIN release_card c ON c.manifest_id=m.id WHERE m.sequence_no>=4 AND m.sequence_no<1000000000 GROUP BY m.sequence_no")
        checks = validators()
        intended = [[p["sequence"], len(load_seed(checks, p)[1])] for p in release_plans()[3:]]
        assert sorted(frozen) == intended, (frozen, intended)
    assert db.query("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() "
                    "AND table_name IN ('knowledge_draft','draft_illustration','editor_review','assistant_session','assistant_turn')") == "5"
    packs = {key(pack): pack for pack in (read(ROOT / "knowledge-data/packages" / name) for name in plan["packages"])}
    verify_packages(db, packs, endpoints)
    print(f"PASS MySQL: {len(cards)} cards / {len(edges)} relations / {len(sources)} sources round trip, {len(packs)} recursive packages")


class Http:
    def __init__(self):
        self.client = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
        self.operations = set()

    def call(self, method, contract_path, url=None, data=None, headers=None, status=200):
        op = EXPECTED["paths"][contract_path][method.lower()]
        self.operations.add(op["operationId"])
        request_headers = headers or {}
        if data is not None:
            request_headers = {**request_headers, "Content-Type": "application/json"}
        request = urllib.request.Request(ORIGIN + SPEC + (url or contract_path), method=method,
                                         data=json.dumps(data).encode() if data is not None else None,
                                         headers=request_headers)
        try:
            response = self.client.open(request, timeout=12)
        except urllib.error.HTTPError as caught:
            response = caught
        with response:
            raw = response.read()
            assert response.code == status, (method, request.full_url, response.code, raw[:600])
            definition = op["responses"][str(status)]
            if "$ref" in definition:
                definition = EXPECTED["components"]["responses"][definition["$ref"].rsplit("/", 1)[-1]]
            if not raw:
                return None
            content_type = response.headers.get_content_type()
            if content_type == "image/png":
                assert content_type in definition["content"] and raw.startswith(b"\x89PNG\r\n\x1a\n")
                assert "no-store" in response.headers["Cache-Control"]
                return raw
            result = raw.decode("utf-8") if content_type == "text/markdown" else json.loads(raw)
            if content_type == "text/markdown" or ("/system-pack" in request.full_url and data.get("format") == "JSON" and status == 200):
                assert response.headers["Content-Disposition"].startswith("attachment;")
            schema = definition["content"][content_type]["schema"]
            error = next(Draft202012Validator({"components": EXPECTED["components"], **schema}).iter_errors(result), None)
            assert error is None, (request.full_url, list(error.path), error.message) if error else ""
            return result

    def get(self, contract_path, url=None, status=200):
        return self.call("GET", contract_path, url, status=status)


def verify_http():
    client = Http()
    configured = (line.partition("=") for line in ENVFILE.read_text().splitlines())
    credentials = {key: value for key, separator, value in configured
                   if separator and key in {"BIZATLAS_LOCAL_PASSWORD", "BIZATLAS_READER_PASSWORD"}}
    password = credentials["BIZATLAS_LOCAL_PASSWORD"]
    client.get("/home", status=401)
    client.call("POST", "/session", data={}, status=403)
    token = client.get("/session/csrf")
    client.call("POST", "/session", data={"username": "owner", "password": password},
                headers={token["headerName"]: token["token"]})
    client.get("/session")
    home = client.get("/home")
    plan = release_plans()[-1]
    latest = plan["sequence"]
    if latest >= 40:
        path = "/manage/module-completeness"
        current = client.get(path)
        previous = client.get(path, path + "?release=39")
        assert current["release"]["sequence"] == latest and previous["release"]["sequence"] == 39
        def onboarding(matrix):
            return next(module for module in matrix["modules"] if module["key"] == "module.membership.onboarding")
        assert onboarding(previous)["coreEmpty"] == 4 and onboarding(current)["coreEmpty"] == 0
        assert onboarding(current)["status"] == "ENGINEERING_READY"
        client.get(path, path + "?release=0", status=400)
        reader = Http()
        auth = reader.get("/session/csrf")
        reader_password = credentials["BIZATLAS_READER_PASSWORD"]
        reader.call("POST", "/session", data={"username": "reader", "password": reader_password},
                    headers={auth["headerName"]: auth["token"]})
        reader.get(path, status=403)
    latest = plan["sequence"]
    topics = read(ROOT / "knowledge-data" / plan["catalog"])["topics"]
    core = read(ROOT / "knowledge-data/catalogs/seed-1.json")["topics"]
    order = [key for key in core if key in topics] + sorted(topics.keys() - core.keys())
    assert [item["key"] for item in home["topics"]] == order
    assert home["views"] == ["atlas", *order] and home["release"]["channel"] == "EXPLORE"
    assert all(item["count"] > 0 for item in home["topics"])
    assert home["release"]["sequence"] == latest
    candidate = client.get("/maps/{view}", "/maps/ecommerce?module=module.ecommerce.order")
    overview = candidate["module"]
    assert overview["title"] == "订单中心" and overview["menus"] and overview["counts"]["FUNCTION"] >= 5
    assert sum(c["type"] == "SCENARIO" and c["ref"]["id"].startswith("scn.order.") for c in overview["knowledge"]) >= 13
    if latest >= 3:
        support = {"price": "ux.pricing.pricebook-editor", "inventory": "ux.inventory.reservation-ledger",
                   "delivery": "ux.delivery.task-console"}
        for module, sample in support.items():
            active = client.get("/maps/{view}", f"/maps/ecommerce?module=module.ecommerce.{module}")["module"]
            assert active["menus"] and any(card["ref"]["id"] == sample for card in active["knowledge"])
            detail = client.get("/knowledge/{id}", f"/knowledge/{sample}")
            assert detail["designExample"]["form"] and detail["summary"]["lifecycle"] == "DRAFT"
            client.get("/knowledge/{id}/versions/{version}", f"/knowledge/{sample}/versions/1?release=2", status=404)
    if latest >= 4:
        systems = client.get("/maps/{view}", "/maps/atlas")
        assert [group["title"] for group in systems["moduleGroups"]] == [
            topics[key]["title"] for key in order if topics[key].get("moduleGroups")
        ]
        assert any(m["key"] == "module.ecommerce.order" for g in systems["moduleGroups"] for m in g["modules"])
        archived = client.get("/maps/{view}", "/maps/ecommerce?module=module.ecommerce.order&release=2")["module"]
        order_scenarios = lambda module: sum(
            c["type"] == "SCENARIO" and c["ref"]["id"].startswith("scn.order.") for c in module["knowledge"]
        )
        assert order_scenarios(archived) == 13 and "CHECK" not in archived["counts"]
        assert order_scenarios(overview) >= 20 and overview["counts"]["CHECK"] >= 3
        targets = {
            "flow.commerce.order-to-settlement": "fn.pricing.create-snapshot",
            "flow.commerce.reverse-after-sale": "fn.coupon.restore",
        }
        for flow, endpoint in targets.items():
            detail = client.get("/knowledge/{id}", f"/knowledge/{flow}")
            assert detail["summary"]["lifecycle"] == "DRAFT"
            assert any(r["target"]["id"] == endpoint for r in detail["relations"])
            client.get("/knowledge/{id}/versions/{version}", f"/knowledge/{flow}/versions/1?release=3", status=404)
    if latest >= 5:
        verify_balanced_content(client, latest)
    if latest >= 8:
        verify_system_pack(client, latest)
    assert len(client.get("/knowledge/{id}", "/knowledge/ux.product.editor")["designExample"]["form"]) >= 3
    client.get("/knowledge/{id}/versions/{version}", "/knowledge/ux.product.editor/versions/1?release=1", status=404)
    client.get("/maps/{view}", "/maps/ecommerce")
    client.get("/domains")
    assert client.get("/domains/{code}", "/domains/domain.shop")["domain"]["count"] > 0
    client.get("/terms")
    assert "CTR" in client.get("/terms/{code}", "/terms/term.ctr")["aliases"]
    shop = client.get("/knowledge/{id}", "/knowledge/ux.shop.list")
    assert any(s["key"] == "layout" and s["provenance"]["kind"] == "INHERITED" for s in shop["sections"])
    exact = "/knowledge/ux.shop.list/versions/2"
    pinned = client.get("/knowledge/{id}/versions/{version}", exact + "?release=1")
    assert pinned["release"]["selection"] == "PINNED"
    raw = client.get("/knowledge/{id}/versions/{version}", exact + "?release=1&representation=RAW")
    assert not any(s["key"] == "layout" for s in raw["sections"])
    assert client.get("/knowledge/{id}/versions", "/knowledge/ux.shop.list/versions")["items"][0]["release"]["sequence"] == latest
    assert client.get("/knowledge/{id}/versions/{version}/relations", exact + "/relations?release=1")["items"]
    assert not client.get("/knowledge/{id}/versions/{version}/diff", exact + "/diff?baseVersion=2&release=1")["changes"]
    ranked = {"店铺": "cap.shop.", "商家入驻": "cap.shop.", "SKU": "ux.product.list", "CTR": "cap.ads.",
              "抽奖超时怎么办": "scn.draw.retry", "B端订单页面": "ux.order.list", "搜推广": "cap.ads."}
    if latest >= 4:
        ranked.update({"Webhook": "check.integration.webhook-replay", "到店自提": "cap.order.store-pickup",
                       "电商逆向全链路": "flow.commerce.reverse-after-sale"})
    if latest >= 5:
        ranked.update({"营销活动全链路": "flow.marketing.campaign-lifecycle", "活动发布": "ux.campaign.release-workbench"})
    if latest >= 6:
        ranked.update({"用户增长全链路": "flow.growth.user-lifecycle", "搜推广告全链路": "flow.discovery.search-reco-ad-delivery"})
    if latest >= 7:
        ranked.update({"CPS": "cap.commercialization.cps", "开放平台接入全链路": "flow.integration.partner-journey",
                       "虚拟交付": "flow.commerce.digital-rights-reconciliation"})
    if latest >= 8:
        ranked.update({"搜索无结果率": "metric.search.zero-result-rate", "广告创意审核台": "ux.ads.creative-review-desk"})
    if latest >= 9:
        verify_exploration_views(client, latest)
        ranked.update({"积分账户与退款复核台": "ux.points.account-console", "积分到期": "rule.points.expiry-and-holds"})
    if latest >= 10:
        verify_reading(client, latest)
    if latest >= 11:
        verify_partner_reading(client, latest)
    if latest >= 12:
        verify_teaching_views(client)
    if latest >= 13:
        verify_commercial_guides(client)
    if latest >= 23:
        contract = "/knowledge/{id}/versions/{version}/illustration"
        path = "/knowledge/model.coupon.funding-receipt/versions/1/illustration"
        assert client.get(contract, path + "?release=23") == (
            ROOT / "knowledge-data/illustrations/coupon-funding-v1.png").read_bytes()
        client.get(contract, path + "?release=22", status=404)
        Http().get(contract, path + "?release=23", status=401)
        ranked.update({"券预算回执": "model.coupon.funding-receipt"})
    if latest >= 24:
        historical_home = client.get("/home", "/home?release=23")
        assert "crm" not in historical_home["views"]
        client.get("/maps/{view}", "/maps/crm?release=23", status=404)
        crm = client.get("/maps/{view}", "/maps/crm?module=module.crm.leads&release=24")
        assert crm["module"]["title"] == "销售线索与跟进" and crm["module"]["depth"] == "D2"
        assert crm["module"]["guides"][0]["key"] == "crm-lead-guide" and crm["module"]["menus"]
        crm_domain = client.get("/domains/{code}", "/domains/domain.crm?release=24")
        assert crm_domain["domain"]["topicKeys"] == ["crm"]
        crm_flow = client.get("/knowledge/{id}", "/knowledge/flow.crm.inquiry-to-deal?release=24")["flowView"]
        assert len(crm_flow["steps"]) == 5 and all(step["guide"]["links"] for step in crm_flow["steps"])
        ranked.update({"CRM 客户": "model.crm.customer-lead-deal", "销售线索跟进工作台": "ux.crm.lead-desk"})
    for query, prefix in ranked.items():
        result = client.get("/search", "/search?" + urllib.parse.urlencode({"q": query}))
        ids = [i["ref"]["id"] for i in result["items"][:4]]
        assert any(id.startswith(prefix) for id in ids), (query, ids)
        print(query, "→", ", ".join(ids))
    missing = client.get("/search", "/search?q=CPS" + ("&release=4" if latest >= 7 else ""))
    assert missing["total"] == 0 and "尚待建设" in missing["gap"]
    match = client.get("/search", "/search?domain=domain.shop&terminal=terminal.ops&limit=1")
    assert match["total"] > 1 and match["nextCursor"]
    encoded = urllib.parse.quote(match["nextCursor"], safe="")
    assert client.get("/search", "/search?domain=domain.shop&terminal=terminal.ops&limit=1&cursor=" + encoded)["items"]
    client.get("/search", "/search?domain=domain.order&terminal=terminal.ops&limit=1&cursor=" + encoded, status=409)
    assert client.get("/search", "/search?purpose=FORMAL_REVIEW")["total"] == 0
    assert "designExample" in client.get("/knowledge/{id}", "/knowledge/ux.order.list")
    drafts = client.get("/manage/drafts")
    assert drafts["workspace"] == home["release"]["workspace"] and isinstance(drafts["items"], list)
    model = client.get("/assistant/model")
    assert "apiKey" not in model and "baseUrl" not in model
    model_token = client.get("/session/csrf")
    empty_scope = urllib.parse.urlencode({"q": "qx7az109nq4", "release": latest, "topic": order[-1]})
    result = client.call("POST", "/assistant/answers", "/assistant/answers?" + empty_scope,
                         {"task": "LEARN", "question": "查找未收录的安全验收关键词"},
                         {model_token["headerName"]: model_token["token"]})
    assert result["status"] == "NO_MATCH" and not result["knowledge"] and not result["findings"]
    client.call("POST", "/assistant/exports", "/assistant/exports?release=" + str(latest),
                {"snapshot": result["snapshot"], "refs": []}, {model_token["headerName"]: model_token["token"]}, status=400)
    token = client.get("/session/csrf")
    client.call("DELETE", "/session", headers={token["headerName"]: token["token"]}, status=204)
    client.get("/home", status=401)
    assert len(client.operations) == 20 + int(latest >= 8) + int(latest >= 23) + int(latest >= 40)
    print(f"PASS HTTP: {len(client.operations)} OpenAPI operations, search ranking, cursor, CSRF and lifecycle")


def verify_exploration_views(client, latest):
    marketing = client.get("/maps/{view}", f"/maps/marketing?release={latest}")
    modules = {module["key"]: module for group in marketing["moduleGroups"] for module in group["modules"]}
    assert modules and all(sum(module["counts"].values()) == module["count"] for module in modules.values())
    assert modules["module.marketing.campaign-center"]["description"] and modules["module.marketing.campaign-center"]["depth"] == "D2"
    flow_refs = {f'{card["ref"]["id"]}@{card["ref"]["version"]}' for card in marketing["flows"]}
    assert set(marketing["flowViews"]) <= flow_refs
    campaign_flow = marketing["flowViews"]["flow.marketing.campaign-lifecycle@1"]
    assert len(campaign_flow["steps"]) == 8 and campaign_flow["steps"][6]["lane"] == "权益中心"
    assert all("guide" not in step for step in campaign_flow["steps"])
    old = client.get("/maps/{view}", "/maps/marketing?release=4")
    assert "flow.marketing.campaign-lifecycle@1" not in old["flowViews"]
    current = client.get("/maps/{view}", f"/maps/membership?release={latest}")
    assert current["flowViews"]["flow.points.order-reward-reversal@1"]["transitions"]
    first_url = f"/maps/ecommerce?release={latest}&limit=50"
    first = client.get("/maps/{view}", first_url)
    if first["nextCursor"]:
        second = client.get("/maps/{view}", first_url + "&cursor=" + urllib.parse.quote(first["nextCursor"], safe=""))
        assert {n["key"] for n in first["nodes"]}.isdisjoint(n["key"] for n in second["nodes"])
    print("PASS exploration views: visible counts, depth, scoped flow presentations and stable capability pagination")


def verify_teaching_views(client):
    flow = "/knowledge/flow.marketing.campaign-lifecycle/versions/1"
    contract = "/knowledge/{id}/versions/{version}"
    current = client.get(contract, flow + "?release=12")
    historical = client.get(contract, flow + "?release=11")
    steps = current["flowView"]["steps"]
    assert len(steps) == 8 and all(step["guide"]["why"] and step["guide"]["links"] for step in steps)
    assert "重新核验审批" in steps[0]["guide"]["rule"] and "原意图" in steps[6]["guide"]["operation"]
    assert "70%" in steps[7]["guide"]["example"]
    assert all("guide" not in step for step in historical["flowView"]["steps"])
    raw = client.get(contract, flow + "?release=12&representation=RAW")
    assert "flowView" not in raw
    route = "/maps/marketing?module=module.marketing.coupon&release="
    current = client.get("/maps/{view}", route + "12")["module"]
    historical = client.get("/maps/{view}", route + "11")["module"]
    assert [guide["key"] for guide in current["guides"]] == ["coupon-handbook", "coupon-practice"]
    assert "guides" not in historical
    print("PASS guided reading: exact step notes, handbook chapters, links, RAW and release isolation")


def verify_commercial_guides(client):
    contract = "/knowledge/{id}/versions/{version}"
    flow = "/knowledge/flow.commercial.billing-settlement/versions/1"
    current = client.get(contract, flow + "?release=13")
    historical = client.get(contract, flow + "?release=12")
    steps = current["flowView"]["steps"]
    assert len(steps) == 7 and all(step["guide"]["output"] for step in steps)
    assert "5 元冲减" in steps[-1]["guide"]["example"] and "flowView" not in historical
    route = "/maps/commercialization?module=module.commercialization.cps&release="
    current = client.get("/maps/{view}", route + "13")["module"]
    previous = client.get("/maps/{view}", route + "12")["module"]
    assert len(current["knowledge"]) == 6 and len(previous["knowledge"]) == 1
    assert current["guides"][0]["key"] == "cps-settlement" and "guides" not in previous
    print("PASS commercial guides: flow inputs and outcomes, CPS exact member reuse and historical membership")


def verify_reading(client, latest):
    path = "/knowledge/flow.discovery.search-reco-ad-delivery"
    contract = "/knowledge/{id}/versions/{version}"
    current = client.get("/knowledge/{id}", path)
    historical = client.get(contract, path + "/versions/1?release=9")
    assert "广告单元" in historical["scope"] and "reading" not in historical
    assert current["summary"]["ref"]["version"] == 2 and "广告单元" not in current["scope"]
    assert current["reading"]["example"]["funnel"][0]["value"] == 10000 and current["flowView"]["steps"]
    for edge in current["relations"]:
        assert any(edge[end] == current["summary"]["ref"] for end in ("source", "target"))
    client.get(contract, path + "/versions/2?release=9", status=404)
    raw = client.get(contract, f"{path}/versions/2?release={latest}&representation=RAW")
    assert "reading" not in raw and "flowView" not in raw
    search = client.get("/search", "/search?" + urllib.parse.urlencode({"q": "搜推广告全链路"}))
    versions = [result["ref"]["version"] for result in search["items"]
                if result["ref"]["id"] == current["summary"]["ref"]["id"]]
    assert versions == [2]
    print("PASS knowledge reading: exact version, release isolation, process projection and scoped search")


def verify_partner_reading(client, latest):
    route = "/maps/open-platform?module=module.open-platform.authorization"
    current = client.get("/maps/{view}", route)["module"]
    assert current["depth"] == "D2"
    assert any(menu["terminal"] == "terminal.merchant" for menu in current["menus"])
    archived = client.get("/maps/{view}", route + "&release=10")["module"]
    assert "depth" not in archived and all(menu["terminal"] != "terminal.merchant" for menu in archived["menus"])
    detail_route = "/knowledge/ux.integration.event-log/versions/1"
    contract = "/knowledge/{id}/versions/{version}"
    log = client.get(contract, f"{detail_route}?release={latest}")
    old = client.get(contract, f"{detail_route}?release=10")
    assert {"投递结果", "业务处理结果"} <= {field["label"] for field in log["designExample"]["fields"]}
    assert "reading" in log and "reading" not in old and "designExample" not in old
    t = client.get("/session/csrf")
    export_route = (f"/maps/open-platform/system-pack?module=module.open-platform.webhook"
                    f"&release={latest}&purpose=RESEARCH&workspace=reference")
    pack = client.call("POST", "/maps/{topic}/system-pack", export_route,
                       {"format": "JSON", "sections": ["UX_PATTERN", "MENU", "CHECK"]},
                       {t["headerName"]: t["token"]})
    assert pack["ready"] and pack["researchPack"] == "pkg.module.partner-integration@2"
    assert any(item["summary"]["ref"]["id"] == "ux.integration.event-log" and item["detail"]["reading"]
               for item in pack["members"])
    print("PASS partner design: release-specific menus, structured pages, exact pack and historical reads")


def verify_system_pack(client, latest):
    token = client.get("/session/csrf")
    headers = {token["headerName"]: token["token"]}
    contract = "/maps/{topic}/system-pack"
    endpoint = f"/maps/discovery/system-pack?module=module.discovery.campaign&release={latest}&purpose=RESEARCH&workspace=reference"
    sections = ["UX_PATTERN", "FLOW", "MENU", "CASE", "FUNCTION", "RULE"]
    select = {"format": "PREVIEW", "sections": sections}
    client.call("POST", contract, endpoint, select, status=403)
    client.call("POST", contract, endpoint, {**select, "sections": []}, headers, status=400)
    view = client.call("POST", contract, endpoint, select, headers)
    expected_pack = "pkg.module.ad-delivery@" + ("2" if latest >= 10 else "1")
    assert view["ready"] and view["researchPack"] == expected_pack
    assert len(view["menus"]) >= 2 and view["relations"] and view["gaps"]
    assert all("detail" not in item for item in view["members"])
    exported = client.call("POST", contract, endpoint, {**select, "format": "JSON"}, headers)
    cards = {item["summary"]["ref"]["id"]: item for item in exported["members"]}
    assert "ux.ads.creative-review-desk" in cards
    assert cards["ux.ads.creative-review-desk"]["detail"]["designExample"]["fields"]
    if latest >= 10:
        flow = cards["flow.discovery.search-reco-ad-delivery"]["detail"]
        assert flow["summary"]["ref"]["version"] == 2 and flow["reading"]["audiences"]["operations"]
    assert exported["release"]["sequence"] == latest and exported["purpose"] == "RESEARCH"
    assert all(card["summary"]["lifecycle"] == "DRAFT" for card in cards.values())
    assert exported["sources"] and cards["case.ads.edited-asset-review"]["evidence"][0]["claimKey"] == "c1"
    document = client.call("POST", contract, endpoint, {**select, "format": "MARKDOWN"}, headers)
    assert "广告创意审核台 · ux.ads.creative-review-desk@1" in document and '"DRAFT"' in document
    history = "/maps/ecommerce/system-pack?module=module.ecommerce.order&release=4&purpose=RESEARCH&workspace=reference"
    archived = client.call("POST", contract, history, {"format": "JSON", "sections": ["UX_PATTERN"]}, headers)
    assert archived["release"]["sequence"] == 4 and archived["ready"]
    assert any(item["summary"]["ref"]["id"] == "ux.generic.list" and item["includedAsDependency"] for item in archived["members"])
    if latest >= 9:
        overview = client.get("/maps/{view}", "/maps/membership?module=module.membership.points")["module"]
        assert len(overview["menus"]) == 2 and overview["counts"]["FUNCTION"] == 3
        points = f"/maps/membership/system-pack?module=module.membership.points&release={latest}&purpose=RESEARCH&workspace=reference"
        wallet = client.call("POST", contract, points, {"format": "JSON", "sections": ["MENU", "FLOW", "RULE"]}, headers)
        assert wallet["researchPack"] == "pkg.module.membership-points@1" and wallet["ready"]
        assert {m["terminal"] for m in wallet["menus"]} == {"terminal.consumer", "terminal.ops"}
        assert any(item["summary"]["ref"]["id"] == "ux.points.consumer-wallet" and item["includedAsDependency"]
                   for item in wallet["members"])
        client.get("/knowledge/{id}/versions/{version}", "/knowledge/ux.points.consumer-wallet/versions/1?release=8", status=404)
    if latest >= 18:
        verify_enhanced_reuse(client, latest, headers)
    print("PASS reuse: exact historical membership, dependency closure, sources, design, Markdown and JSON")



def verify_enhanced_reuse(client, latest, headers):
    """核对网页、检索及研究包对同一精确知识的复用及选集限制。"""
    contract = "/maps/{topic}/system-pack"

    def pack(topic, module, selected, format="JSON", release=latest):
        path = f"/maps/{topic}/system-pack?module=module.{topic}.{module}&release={release}&purpose=RESEARCH&workspace=reference"
        return client.call("POST", contract, path, {"format": format, "sections": selected}, headers)

    def member(bundle, id):
        return next(item["detail"] for item in bundle["members"] if item["summary"]["ref"]["id"] == id)

    def search(query, release):
        params = urllib.parse.urlencode({"q": query, "release": release, "limit": 50})
        return client.get("/search", "/search?" + params)["items"]

    account_id = "ux.account.identity-detail"
    account = client.get("/knowledge/{id}/versions/{version}", f"/knowledge/{account_id}/versions/2?release={latest}")
    from_pack = member(pack("membership", "account", ["CAPABILITY", "SCENARIO", "FUNCTION", "UX_PATTERN"]), account_id)
    assert from_pack["reading"] == account["reading"] and from_pack["designExample"] == account["designExample"]
    assert any(card["ref"] == account["summary"]["ref"] and card["readingBrief"] == account["reading"]["brief"]
               for card in search("待确认联系地址", latest))
    assert all(card["ref"]["version"] == 1 and "readingBrief" not in card
               for card in search("待确认联系地址", 13) if card["ref"]["id"] == account_id)
    assert any(card["ref"] == account["summary"]["ref"] for card in search("绑定关系切换后", latest))
    assert all("readingBrief" not in card for card in search("导入配送说明前发现重复对象", 17)
               if card["ref"]["id"] == "cap.admin.import-preflight")
    assert any(card["ref"]["id"] == "cap.admin.import-preflight" for card in search("导入配送说明前发现重复对象", latest))
    module = client.get("/maps/{view}", f"/maps/membership?module=module.membership.account&release={latest}")["module"]
    assert any(item["ref"] == account["summary"]["ref"] and item["readingBrief"] == account["reading"]["brief"]
               for item in module["knowledge"])

    flow_id = "flow.coupon.lifecycle"
    flow = client.get("/knowledge/{id}/versions/{version}", f"/knowledge/{flow_id}/versions/1?release={latest}")
    full_sections = ["FLOW", "FUNCTION", "RULE", "UX_PATTERN", "SCENARIO", "CAPABILITY", "CHECK", "DOMAIN_MODEL", "METRIC", "MENU"]
    full = pack("marketing", "coupon", full_sections)
    assert member(full, flow_id)["flowView"]["steps"] == flow["flowView"]["steps"]
    narrow = pack("marketing", "coupon", ["FLOW"])
    assert member(narrow, flow_id)["flowView"]["steps"]
    assert not any("guide" in step for step in member(narrow, flow_id)["flowView"]["steps"])
    assert any("选集之外" in gap for gap in narrow["gaps"])
    markdown = pack("marketing", "coupon", full_sections, "MARKDOWN")
    assert '"flowView"' in markdown and '"guide"' in markdown
    assert flow["flowView"]["steps"][0]["guide"]["why"] in markdown
    historical = pack("membership", "account", ["UX_PATTERN"], release=13)
    historical_account = member(historical, account_id)
    assert historical_account["summary"]["ref"]["version"] == 1
    assert not any(key in historical_account for key in ("reading", "designExample"))
    if latest >= 22:
        base = "/knowledge/cap.generic.management/versions/"
        old = client.get("/knowledge/{id}/versions/{version}", base + "1?release=21")
        updated = client.get("/knowledge/{id}/versions/{version}", base + "2?release=22")
        assert old["summary"]["ref"]["version"] == 1 and "reading" not in old
        assert updated["summary"]["ref"]["version"] == 2 and "最终回执" in updated["reading"]["brief"]
        assert any("提交前检查对象版本" in edge["reason"] for edge in updated["relations"])
        client.get("/knowledge/{id}/versions/{version}", base + "2?release=21", status=404)
    print("PASS enhanced reuse: release-aware search, system summary, prototype and scoped flow guides in JSON/Markdown")

def verify_balanced_content(client, latest):
    steps = {
        5: ("marketing", "campaign-center", "ux.campaign.release-workbench",
            {"flow.marketing.campaign-lifecycle": "fn.benefit.reconcile-intent"}),
        6: ("membership", "segments", "ux.membership.segment-preview",
            {"flow.discovery.search-reco-ad-delivery": "cap.discovery.budget-bid",
             "flow.growth.user-lifecycle": "cap.membership.retention"}),
        7: ("ecommerce", "delivery", "ux.delivery.digital-rights-desk",
            {"flow.commercial.billing-settlement": "cap.commercialization.cps",
             "flow.integration.partner-journey": "cap.integration.authorization",
             "flow.commerce.digital-rights-reconciliation": "fn.commercial.approve-credit-adjustment"}),
    }
    for sequence, (topic, module, sample, flows) in steps.items():
        if sequence > latest:
            break
        scope = f"release={sequence}"
        path = f"/maps/{topic}?module=module.{topic}.{module}&{scope}"
        active = client.get("/maps/{view}", path)["module"]
        assert any(x["ref"]["id"] == sample for menu in active["menus"] for x in menu["entries"]), path
        preview = client.get("/knowledge/{id}/versions/{version}", f"/knowledge/{sample}/versions/1?{scope}")
        assert preview["summary"]["lifecycle"] == "DRAFT" and preview["designExample"]["form"]
        for flow, target in flows.items():
            path = f"/knowledge/{flow}/versions/1?release="
            detail = client.get("/knowledge/{id}/versions/{version}", path + str(sequence))
            assert detail["summary"]["lifecycle"] == "DRAFT"
            assert any(e["target"]["id"] == target for e in detail["relations"]), flow
            client.get("/knowledge/{id}/versions/{version}", path + str(sequence - 1), status=404)
    for sequence in (4, latest):
        plan = release_plans()[sequence - 1]
        catalog = read(ROOT / "knowledge-data" / plan["catalog"])
        expected = {m["key"]: len(m["refs"]) for t in catalog["topics"].values()
                    for g in t["moduleGroups"] for m in g["modules"]}
        visible = client.get("/maps/{view}", f"/maps/atlas?release={sequence}")["moduleGroups"]
        assert {m["key"]: m["count"] for g in visible for m in g["modules"]} == expected, sequence


if __name__ == "__main__":
    verify_mysql()
    verify_http()
