"""Walk reproducible BizAtlas system design tasks against a pinned local release."""

import argparse
import csv
import json
import os
import subprocess
import sys
from concurrent.futures import ThreadPoolExecutor
from functools import lru_cache
from pathlib import Path
from urllib.parse import urlencode

from verify_mvp import ENVFILE, Http, ORIGIN, ROOT

CATALOG = ROOT / "docs/delivery/bizatlas-v1/business-acceptance/tasks.tsv"
SECTIONS = ("CAPABILITY", "SCENARIO", "FUNCTION", "MENU", "UX_PATTERN", "FLOW", "RULE", "METRIC",
            "CHECK", "CASE", "DOMAIN_MODEL", "ACCESS_PATTERN")
DESIGN_ARTIFACTS = ("CAPABILITY", "SCENARIO", "FUNCTION", "MENU", "UX_PATTERN", "FLOW", "RULE", "CHECK")


def exact(ref):
    return f"{ref['id']}@{ref['version']}"


def tasks():
    with CATALOG.open(encoding="utf-8") as stream:
        rows = csv.reader(stream, delimiter="\t")
        next(rows)
        for row in rows:
            number, title, brief, primary, neighbors, clauses = row
            yield number, title, brief, primary, neighbors.split(",") if neighbors else [], clauses.split(";")


def login(config):
    client = Http()
    post(client, "/session", None, {"username": "owner", "password": config["BIZATLAS_LOCAL_PASSWORD"]})
    return client


def post(client, route, target, body):
    token = client.get("/session/csrf")
    return client.call("POST", route, target, body, {token["headerName"]: token["token"]})


def evidence_excerpt(detail, terms):
    """单张卡具备整条业务判断所需的术语时才作候选依据，目录标签和关联标题不计。"""
    segments = [section["text"] for section in detail.get("sections", []) if section.get("text")]
    reading = detail.get("reading") or {}
    for field in ("brief", "example"):
        item = reading.get(field)
        if item:
            segments.append(item if isinstance(item, str) else json.dumps(item, ensure_ascii=False))
    if not segments:
        return None
    words = [part.split("|") for part in terms.split(",")]
    normalized = " ".join(segments).casefold()
    if not all(any(word.casefold() in normalized for word in alternatives) for alternatives in words):
        return None
    matched = [s for s in segments if any(word.casefold() in s.casefold() for part in words for word in part)]
    return " ".join(matched)[:480]


def run(release, config):
    @lru_cache(maxsize=None)
    def pack(module, grants):
        client = login(config)
        topic = module.split(".")[0]
        route = f"/maps/{topic}/system-pack?" + urlencode(
            dict(module=f"module.{module}", release=release, purpose="RESEARCH", workspace="reference"))
        scope = {} if grants is None else {"grantsOperatingQualification": grants}
        result = post(client, "/maps/{topic}/system-pack", route, {"format": "PREVIEW", "sections": SECTIONS, **scope})
        if result["ready"]:
            result = post(client, "/maps/{topic}/system-pack", route, {"format": "JSON", "sections": SECTIONS, **scope})
        else:
            # 依赖门禁阻止整包导出时仍可读取已授权单项，保留整包不能用的原因。
            if not result["members"]:
                target = f"/maps/{topic}?" + urlencode(dict(module=f"module.{module}", release=release, limit=1))
                overview = client.get("/maps/{view}", target)["module"]
                result["members"] = [{"summary": item} for item in overview["knowledge"]]
                result["menus"] = overview["menus"]
            for item in result["members"]:
                ref = item["summary"]["ref"]
                url = f"/knowledge/{ref['id']}/versions/{ref['version']}?release={release}"
                item["detail"] = client.get("/knowledge/{id}/versions/{version}", url)
        assert result["release"]["sequence"] == release and result["purpose"] == "RESEARCH"
        return result

    def inspect(task):
        number, title, brief, primary, neighbors, clauses = task
        client = login(config)
        names = [primary, *neighbors]
        # BA12 的原始需求明确写了获准营业，选集据此判定该场景的条件。
        grants = True if release >= 53 and number == "BA12" else None
        packs = [pack(name, grants) for name in names]
        members = {exact(item["summary"]["ref"]): item for research in packs for item in research["members"]}
        sections = {item["summary"]["type"] for item in members.values()}
        if any(research["menus"] for research in packs):
            sections.add("MENU")
        proofs = {}
        missing = []
        for clause in clauses:
            candidates = {}
            for ref, item in members.items():
                excerpt = evidence_excerpt(item["detail"], clause)
                if excerpt:
                    candidates[ref] = {"title": item["summary"]["title"], "excerpt": excerpt}
            if candidates:
                proofs[clause] = dict(list(candidates.items())[:8])
            else:
                missing.append(clause)
        advice = post(client, "/projects/recommendations", None,
                      {"release": release, "context": {"goal": brief, "systems": []}})
        planned = {item["choice"]["module"]: [exact(e["ref"]) for e in item["evidence"]]
                   for item in advice["candidates"] if item["evidence"]}
        selected = {name: planned[f"module.{name}"] for name in names if f"module.{name}" in planned}

        proofs_by_ref = {ref: proof for matches in proofs.values() for ref, proof in matches.items()}
        if proofs_by_ref:
            reading_ref = next(iter(proofs_by_ref))
            keyword = proofs_by_ref[reading_ref]["title"]
        else:
            reading_ref = next(iter(members), None)
            keyword = members[reading_ref]["summary"]["title"] if reading_ref else title
        prompt = {"task": "LEARN", "question": brief + "请根据证据说明至少一个决定及其异常回执。",
                  "retrieveOnly": True, "allowExternal": False}

        def retrieve(query):
            target = "/assistant/answers?" + urlencode(dict(q=query, release=release))
            answer = post(client, "/assistant/answers", target, prompt)
            assert answer["release"]["sequence"] == release and answer["status"] in {"RETRIEVAL_ONLY", "NO_MATCH"}
            return sorted({exact(card["ref"]) for card in answer["knowledge"]} & proofs_by_ref.keys())

        assistant_hits = retrieve(title)
        assisted = assistant_hits or (retrieve(keyword) if reading_ref else [])
        return dict(id=number, title=title, primary=primary, modules=names, keyword=keyword, proof=proofs, missingRules=missing,
                    missingArtifacts=[section for section in DESIGN_ARTIFACTS if section not in sections],
                    plan=selected, planMissing=[name for name in names if name not in selected],
                    packSections=sorted(sections), packGaps={name: research["gaps"] for name, research in zip(names, packs)},
                    packIssues={name: research["issues"] for name, research in zip(names, packs) if not research["ready"]},
                    dependencies=sum(len(research["relations"]) for research in packs),
                    assistant=assistant_hits, assistantWithExactTitle=assisted, reading=reading_ref)

    with ThreadPoolExecutor(max_workers=4) as pool:
        return list(pool.map(inspect, tasks()))


def inspect_mcp(release, config, receipts, out):
    requests = [{"jsonrpc": "2.0", "id": 1, "method": "initialize", "params": {
        "protocolVersion": "2025-11-25", "capabilities": {},
        "clientInfo": {"name": "bizatlas-business-task-verification", "version": "1"},
    }}, {"jsonrpc": "2.0", "method": "notifications/initialized"}]
    probes = []

    def enqueue(name, arguments):
        number = len(requests) + 1
        requests.append({"jsonrpc": "2.0", "id": number, "method": "tools/call",
                         "params": {"name": name, "arguments": {"release": release, **arguments}}})
        return number

    for row in receipts:
        primary = row["primary"]
        module = enqueue("get_business_system", {"module": f"module.{primary}", "topic": primary.split(".")[0]})
        knowledge = None
        if row["reading"]:
            stable, version = row["reading"].split("@")
            knowledge = enqueue("get_knowledge", {"card": stable, "version": int(version)})
        pack = None
        if release >= 53 and row["id"] == "BA12":
            pack = enqueue("export_knowledge_package", {"module": f"module.{primary}", "topic": primary.split(".")[0],
                           "sections": list(SECTIONS), "preview": False, "grantsOperatingQualification": True})
        probes.append((module, knowledge, pack))
    completed = subprocess.run([sys.executable, str(ROOT / "scripts/bizatlas_mcp.py")], check=True, timeout=200,
                               input="\n".join(map(json.dumps, requests)) + "\n", text=True, capture_output=True,
                               env={**os.environ, "BIZATLAS_MCP_ORIGIN": ORIGIN, "BIZATLAS_MCP_USERNAME": "owner",
                                    "BIZATLAS_MCP_PASSWORD": config["BIZATLAS_LOCAL_PASSWORD"]})
    out.with_suffix(".mcp.jsonl").write_text(completed.stdout, encoding="utf-8")
    responses = {row["id"]: row for line in completed.stdout.splitlines() if "id" in (row := json.loads(line))}

    def payload(number):
        response = responses.get(number, {}).get("result", {})
        if response.get("isError") or not response.get("content"):
            return {}
        return json.loads(response["content"][0]["text"])

    for row, (module, knowledge, pack) in zip(receipts, probes, strict=True):
        system = payload(module)
        text = payload(knowledge)
        reference = (text.get("summary") or {}).get("ref")
        row["mcp"] = (
            row["primary"] in json.dumps(system, ensure_ascii=False)
            and reference is not None and exact(reference) == row["reading"] and bool(text.get("sections"))
        )
        if pack is not None:
            export = payload(pack)
            if "payload" in export:
                export = export["payload"]
            row["mcpConditionalPack"] = "cap.generic.audit" in json.dumps(export, ensure_ascii=False)
            assert row["mcpConditionalPack"], row["id"]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--release", required=True, type=int)
    parser.add_argument("--out", required=True, type=Path)
    args = parser.parse_args()
    config = dict(line.split("=", 1) for line in ENVFILE.read_text().splitlines() if "=" in line)
    args.out.parent.mkdir(parents=True, exist_ok=True)
    receipts = run(args.release, config)
    inspect_mcp(args.release, config, receipts, args.out)
    args.out.write_text(json.dumps({"release": args.release, "tasks": receipts}, ensure_ascii=False, indent=2) + "\n",
                        encoding="utf-8")
    for row in receipts:
        print(row["id"], row["title"], "待证", row["missingRules"], row["missingArtifacts"],
              "规划", row["planMissing"], "AI", len(row["assistant"]), "MCP", row["mcp"])


if __name__ == "__main__":
    main()
