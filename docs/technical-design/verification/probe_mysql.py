"""Run the Stage 06 data and API shape probe against an isolated, disposable MySQL container."""
import argparse
import hashlib
import json
import subprocess
import time
import uuid
from pathlib import Path

from jsonschema import Draft202012Validator
from openapi_spec_validator import validate

DESIGN = Path(__file__).resolve().parents[1]
ROOT = DESIGN.parents[1]
SOURCE = ROOT / "knowledge-data"
SCHEMA = "bizatlas_probe"


def read(path):
    return json.loads(path.read_text(encoding="utf-8"))


def encoded(value):
    return json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(",", ":"))


def digest(value):
    return hashlib.sha256(encoded(value).encode()).digest()


def ref(record):
    return f"{record['id']}@{record['version']}"


def check(condition, description):
    if not condition:
        raise RuntimeError(description)


def literal(value):
    if value is None:
        return "NULL"
    if isinstance(value, bool):
        return str(int(value))
    if isinstance(value, int):
        return str(value)
    if isinstance(value, bytes):
        return "UNHEX('" + value.hex() + "')"
    payload = value if isinstance(value, str) else encoded(value)
    # SQL value encoding avoids SQL-string escaping and preserves full Unicode.
    return "CONVERT(UNHEX('" + payload.encode().hex() + "') USING utf8mb4)"


class MysqlProbe:
    def __init__(self, container):
        self.container = container

    def query(self, sql):
        command = ["docker", "exec", "-i", self.container, "mysql", "-uroot", "--batch",
                   "--raw", "--skip-column-names", "--default-character-set=utf8mb4", SCHEMA]
        return subprocess.run(command, input=sql, check=True, capture_output=True, text=True).stdout.strip()

    def rows(self, sql):
        return [json.loads(line) for line in self.query(sql).splitlines()]

    def migrate(self):
        for file in sorted((DESIGN / "sql").glob("V*.sql"),
                           key=lambda p: tuple(map(int, p.name[1:].split("__")[0].split("_")))):
            self.query(file.read_text(encoding="utf-8"))
        check(self.query("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()") == "34",
              "Wrong physical table count")
        for table in ("TABLES", "COLUMNS"):
            column = "TABLE_COMMENT" if table == "TABLES" else "COLUMN_COMMENT"
            check(self.query(f"SELECT COUNT(*) FROM information_schema.{table} WHERE table_schema=DATABASE() AND {column}=''") == "0",
                  f"Missing DDL comments in {table}")


def insert(sql, table, **cols):
    sql.append(f"INSERT INTO {table} ({','.join(cols)}) VALUES ({','.join(literal(v) for v in cols.values())});")


def seed(probe):
    baseline = read(SOURCE / "releases.json")[0]
    batches = [read(SOURCE / folder / "batch.json") for folder in baseline["batches"]]
    cards = {ref(card): card for batch in batches for card in batch["cards"]}
    catalog = read(SOURCE / baseline["catalog"])
    registry = read(SOURCE / baseline["sources"])
    packs = {ref(pack): pack for pack in (read(SOURCE / "packages" / name) for name in baseline["packages"])}
    sql = ["SET time_zone = '+00:00';", "START TRANSACTION;"]
    insert(sql, "account", id=1, login_key="probe-owner", person_key="fixture-owner")
    insert(sql, "workspace", id=1, workspace_key="probe", space_type="PERSONAL", personal_account_id=1, name="构拟隔离工作空间")
    insert(sql, "taxonomy_version", id=1, version_key=catalog["version"])
    terms = {}
    term_dims = dict(catalog["classification"])
    term_dims["domain"] = sorted({d for topic in catalog["topics"].values() for d in topic["domains"]})
    for dimension, codes in term_dims.items():
        for code in codes:
            term_id = len(terms) + 1
            terms[dimension, code] = term_id
            insert(sql, "taxonomy_term", id=term_id, taxonomy_id=1, dimension=dimension, term_code=code,
                   label=code, definition="试编词表投影")
    insert(sql, "taxonomy_term", id=900, taxonomy_id=1, dimension="term", term_code="term.ctr",
           label="点击率", definition="构拟别名验证项")
    insert(sql, "term_alias", term_id=900, normalized_alias="ctr", display_alias="CTR")
    source_ids = {key: i for i, key in enumerate(registry, 1)}
    for key, metadata in registry.items():
        insert(sql, "source_record", id=source_ids[key], workspace_id=1, source_key=key, revision_no=1, metadata=metadata)
    card_ids = {key: i for i, key in enumerate(cards, 1)}
    claim_id = 0
    for key, card in cards.items():
        internal = card_ids[key]
        classification = card["classification"]
        insert(sql, "knowledge_item", id=internal, workspace_id=1, stable_id=card["id"], type_code=card["type"])
        insert(sql, "knowledge_version", id=internal, item_id=internal, version_no=card["version"], taxonomy_id=1,
               title=card["title"], summary=card["summary"], scope_text=card["scope"], owner_label=card["owner"],
               author_account_id=1, declared_state=card["state"], body=card["body"], wire_classification=classification,
               applicability=card.get("applicability"), generation=card.get("generation"), content_sha=digest(card))
        insert(sql, "search_document", version_id=internal, input_sha=digest(card), title=card["title"],
               search_text=" ".join([card["summary"], *card["body"].values()]))
        dimensions = {dimension: classification[dimension] for dimension in term_dims if dimension in classification}
        main = dimensions["domain"]
        dimensions["domain"] = [main, *classification.get("relatedDomains", [])]
        for dimension, values in dimensions.items():
            for code in [values] if isinstance(values, str) else values:
                insert(sql, "version_facet", version_id=internal, term_id=terms[dimension, code], is_primary=code == main)
        for position, claim in enumerate(card["claims"]):
            claim_id += 1
            insert(sql, "knowledge_claim", id=claim_id, version_id=internal, claim_key=claim["id"], position=position,
                   kind=claim["kind"], claim_text=claim["text"], declared_level=claim["level"])
            for position, item in enumerate(claim.get("evidence", [])):
                insert(sql, "evidence_link", claim_id=claim_id, source_id=source_ids[item["source"]], position=position,
                       locator=item["locator"], stance=item["stance"])
    relations, relation_ids, endpoints = {}, {}, {}
    for batch in batches:
        local = {card["id"]: ref(card) for card in batch["cards"]}
        for edge in batch["relations"]:
            key = ref(edge)
            def exact(value):
                return local[value[6:]] if value.startswith("local:") else value
            source, target = exact(edge["source"]), exact(edge["target"])
            edge_id = len(relations) + 1
            relations[key], relation_ids[key], endpoints[key] = edge, edge_id, (source, target)
            insert(sql, "relation_version", id=edge_id, workspace_id=1, stable_id=edge["id"], version_no=edge["version"],
                   source_vid=card_ids[source], target_vid=card_ids[target], source_endpoint=edge["source"],
                   target_endpoint=edge["target"], type_code=edge["type"], declared_state=edge["state"],
                   declared_level=edge["evidenceLevel"], reason=edge["reason"], condition_json=edge.get("conditions"),
                   is_primary=edge.get("primary"), strength=edge.get("strength"), inherit_paths=edge.get("inherit"),
                   override_paths=edge.get("override"), from_day=edge.get("effectiveFrom"), until_day=edge.get("effectiveUntil"),
                   assertion_sha=digest({"source": source, "target": target, "type": edge["type"], "conditions": edge.get("conditions")}))
            for position, evidence in enumerate(edge.get("evidence", [])):
                insert(sql, "evidence_link", relation_id=edge_id, source_id=source_ids[evidence["source"]],
                       position=position, locator=evidence["locator"], stance=evidence["stance"])
    package_ids = {key: i for i, key in enumerate(packs, 1)}
    for key, pack in packs.items():
        insert(sql, "collection_version", id=package_ids[key], workspace_id=1, collection_key=pack["id"], version_no=pack["version"],
               taxonomy_id=1, kind="PACKAGE", title=pack["title"], payload=pack)
    for key, pack in packs.items():
        entries = [("CARD", card_ids[mem["ref"]], mem["role"], mem["reason"]) for mem in pack["members"]]
        entries += [("RELATION", relation_ids[r], None, None) for r in pack["relations"]]
        entries += [("DEPENDENCY", package_ids[p], None, None) for p in pack["dependsOn"]]
        for i, (kind, target, role, note) in enumerate(entries):
            foreign = {"CARD": "card_version_id", "RELATION": "relation_version_id", "DEPENDENCY": "dependency_id"}[kind]
            insert(sql, "collection_entry", collection_id=package_ids[key], entry_key=f"entry-{i}", position=i,
                   label=kind, entry_kind=kind, member_role=role, note=note, **{foreign: target})
    probe.query("\n".join([*sql, "COMMIT;"]))
    return cards, registry, relations, endpoints, packs, card_ids


def optional(record, key, value):
    if value is not None:
        record[key] = value


def reconstruct(probe, *, seed_only=False):
    claim_evidence, edge_evidence = {}, {}
    for claim, edge, key, locator, stance in probe.rows(
        "SELECT JSON_ARRAY(e.claim_id,e.relation_id,s.source_key,e.locator,e.stance) FROM evidence_link e "
        "JOIN source_record s ON s.id=e.source_id ORDER BY e.position"
    ):
        group, id = (claim_evidence, claim) if claim is not None else (edge_evidence, edge)
        group.setdefault(id, []).append(dict(source=key, locator=locator, stance=stance))
    claims = {}
    for id, version, key, kind, text, level in probe.rows(
        "SELECT JSON_ARRAY(id,version_id,claim_key,kind,claim_text,declared_level) FROM knowledge_claim ORDER BY position"
    ):
        claim = dict(id=key, kind=kind, text=text, level=level)
        optional(claim, "evidence", claim_evidence.get(id))
        claims.setdefault(version, []).append(claim)
    cards = {}
    scope = " WHERE k.stable_id NOT LIKE 'editor.%'" if seed_only else ""
    for row in probe.rows(
        "SELECT JSON_ARRAY(v.id,k.stable_id,v.version_no,k.type_code,v.title,v.summary,v.scope_text,v.owner_label,"
        "v.declared_state,v.body,v.wire_classification,v.applicability,v.generation) "
        "FROM knowledge_version v JOIN knowledge_item k ON k.id=v.item_id" + scope
    ):
        columns = ("id", "version", "type", "title", "summary", "scope", "owner", "state", "body", "classification",
                   "applicability", "generation")
        card = {key: value for key, value in zip(columns, row[1:]) if value is not None}
        card["claims"] = claims[row[0]]
        cards[ref(card)] = card
    edges, endpoints = {}, {}
    for id, fields, source_id, target_id, sv, tv in probe.rows(
        "SELECT JSON_ARRAY(r.id,JSON_ARRAY(r.stable_id,r.version_no,r.type_code,r.source_endpoint,r.target_endpoint,"
        "r.reason,r.declared_state,r.declared_level,r.condition_json,r.is_primary,r.strength,r.inherit_paths,r.override_paths,"
        "CAST(r.from_day AS CHAR),CAST(r.until_day AS CHAR)),si.stable_id,ti.stable_id,s.version_no,t.version_no) "
        "FROM relation_version r JOIN knowledge_version s ON r.source_vid=s.id JOIN knowledge_version t ON r.target_vid=t.id "
        "JOIN knowledge_item si ON s.item_id=si.id JOIN knowledge_item ti ON t.item_id=ti.id"
    ):
        columns = ("id", "version", "type", "source", "target", "reason", "state", "evidenceLevel", "conditions",
                   "primary", "strength", "inherit", "override", "effectiveFrom", "effectiveUntil")
        edge = {key: value for key, value in zip(columns, fields) if value is not None}
        if "primary" in edge:
            edge["primary"] = bool(edge["primary"])
        optional(edge, "evidence", edge_evidence.get(id))
        edges[ref(edge)] = edge
        endpoints[ref(edge)] = (f"{source_id}@{sv}", f"{target_id}@{tv}")
    return cards, edges, endpoints


def verify_packages(probe, packs, endpoints):
    originals = {ref(pack): pack for (pack,) in probe.rows("SELECT JSON_ARRAY(payload) FROM collection_version WHERE kind='PACKAGE'")}
    check(originals == packs, "Package original manifests differ")
    entries = {}
    for id, owner, ver, kind, target, obj_ver in probe.rows(
        "SELECT JSON_ARRAY(e.collection_id,c.collection_key,c.version_no,e.entry_kind,"
        "COALESCE(k.stable_id,r.stable_id,d.collection_key),COALESCE(v.version_no,r.version_no,d.version_no)) "
        "FROM collection_entry e JOIN collection_version c ON c.id=e.collection_id "
        "LEFT JOIN knowledge_version v ON v.id=e.card_version_id LEFT JOIN knowledge_item k ON k.id=v.item_id "
        "LEFT JOIN relation_version r ON r.id=e.relation_version_id LEFT JOIN collection_version d ON d.id=e.dependency_id "
        "WHERE c.kind='PACKAGE' ORDER BY e.collection_id,e.position"
    ):
        entries.setdefault(f"{owner}@{ver}", {}).setdefault(kind, []).append(f"{target}@{obj_ver}")

    def expand(key, seen):
        check(key not in seen, "Unexpected package cycle")
        records = entries[key]
        cards, edges = set(records.get("CARD", [])), set(records.get("RELATION", []))
        for dep in records.get("DEPENDENCY", []):
            more_cards, more_edges = expand(dep, seen | {key})
            cards |= more_cards
            edges |= more_edges
        check(all(set(endpoints[edge]) <= cards for edge in edges), f"Package endpoint closure failure {key}")
        return cards, edges

    for key, pack in packs.items():
        row = entries[key]
        check(row.get("CARD", []) == [m["ref"] for m in pack["members"]], f"Member order {key}")
        check(row.get("RELATION", []) == pack["relations"] and row.get("DEPENDENCY", []) == pack["dependsOn"], f"Manifest relations {key}")
        cards, edges = expand(key, set())
        print(f"{key} {len(cards)} cards / {len(edges)} relations")


def verify_visibility(probe, ids):
    def exposed(channel):
        return int(probe.query(
            "SELECT COUNT(*) FROM release_head h JOIN release_card c ON c.manifest_id=h.manifest_id "
            "JOIN knowledge_version v ON v.id=c.version_id WHERE v.state<>'WITHDRAWN' "
            "AND (h.channel<>'FORMAL' OR (v.state='PUBLISHED' "
            "AND EXISTS (SELECT 1 FROM knowledge_claim qc WHERE qc.version_id=v.id) "
            "AND NOT EXISTS (SELECT 1 FROM knowledge_claim qc WHERE qc.version_id=v.id AND "
            "COALESCE((SELECT g.effective_level FROM governance_record g WHERE g.target_kind='CLAIM' "
            "AND g.target_pk=qc.id AND g.effective_level IS NOT NULL ORDER BY g.id DESC LIMIT 1),'E0')<>'E2'))) "
            "AND h.channel=" + literal(channel)
        ))
    check(probe.query("SELECT COUNT(*) FROM knowledge_version WHERE state='DRAFT'") == "62"
          and exposed("EXPLORE") == exposed("FORMAL") == 0, "Seed read before approval")
    sql = ["START TRANSACTION;"]
    insert(sql, "release_manifest", id=1, workspace_id=1, channel="EXPLORE", sequence_no=1, taxonomy_id=1, author_id=1)
    shop = ids["ux.shop.list@2"]
    base = ids["ux.generic.list@2"]
    for key in (shop, base):
        insert(sql, "governance_record", workspace_id=1, target_kind="CARD", target_pk=key, decision="EXPLORATION_ALLOWED",
               actor_id=1, actor_person_key="fixture-owner", reason="仅用于本地构拟政策测试")
        insert(sql, "release_card", manifest_id=1, item_id=key, version_id=key)
    insert(sql, "release_head", workspace_id=1, channel="EXPLORE", manifest_id=1)
    probe.query("\n".join([*sql, "UPDATE policy_clock SET epoch=epoch+1 WHERE id=1;", "COMMIT;"]))
    check(exposed("EXPLORE") == 2 and exposed("FORMAL") == 0, "Research visibility affected formal channel")
    # Separate synthetic identity confirms a formal head can coexist without promoting any real seed.
    fixture = 10000
    sql = ["START TRANSACTION;"]
    insert(sql, "account", id=2, login_key="probe-reviewer", person_key="fixture-reviewer")
    insert(sql, "knowledge_item", id=fixture, workspace_id=1, stable_id="tech.fixture.formal", type_code="TECHNIQUE")
    insert(sql, "knowledge_version", id=fixture, item_id=fixture, version_no=1, taxonomy_id=1, title="构拟发布",
           summary="验证独立频道", scope_text="仅隔离构拟环境", owner_label="试验", author_account_id=1,
           declared_state="DRAFT", state="PUBLISHED", body={"fit":"构拟", "mechanism":"构拟", "tradeoff":"构拟"},
           wire_classification={"domain":"domain.admin","topic":"b-end"}, content_sha=digest("fixture-formal"))
    insert(sql, "knowledge_claim", id=fixture, version_id=fixture, claim_key="c1", position=0, kind="DESIGN_ADVICE",
           claim_text="验证正式投影", declared_level="E0")
    insert(sql, "governance_record", workspace_id=1, target_kind="CLAIM", target_pk=fixture, decision="EVIDENCE_CHECKED",
           effective_level="E2", actor_id=2, actor_person_key="fixture-reviewer", reason="仅模拟已核验记录")
    insert(sql, "release_manifest", id=2, workspace_id=1, channel="FORMAL", sequence_no=1, taxonomy_id=1, author_id=2)
    insert(sql, "release_card", manifest_id=2, item_id=fixture, version_id=fixture)
    insert(sql, "release_head", workspace_id=1, channel="FORMAL", manifest_id=2)
    probe.query("\n".join([*sql, "UPDATE policy_clock SET epoch=epoch+1 WHERE id=1;", "COMMIT;"]))
    check(exposed("FORMAL") == 1 and probe.query("SELECT COUNT(*) FROM knowledge_version WHERE state='DRAFT'") == "62",
          "Constructed formal publish promoted seed candidates")
    sql = ["START TRANSACTION;"]
    insert(sql, "governance_record", workspace_id=1, target_kind="CLAIM", target_pk=fixture, decision="EVIDENCE_CHECKED",
           effective_level="E1", actor_id=2, actor_person_key="fixture-reviewer", reason="构拟降级")
    probe.query("\n".join([*sql, "UPDATE policy_clock SET epoch=epoch+1 WHERE id=1;", "COMMIT;"]))
    check(exposed("FORMAL") == 0, "Ineligible evidence was formally exposed")
    sql = ["START TRANSACTION;"]
    insert(sql, "governance_record", workspace_id=1, target_kind="CLAIM", target_pk=fixture, decision="EVIDENCE_CHECKED",
           effective_level="E2", actor_id=2, actor_person_key="fixture-reviewer", reason="构拟复核")
    probe.query("\n".join([*sql, "UPDATE policy_clock SET epoch=epoch+1 WHERE id=1;", "COMMIT;"]))
    probe.query(
        "INSERT INTO knowledge_version (item_id,version_no,taxonomy_id,title,summary,scope_text,owner_label,author_account_id,"
        "declared_state,body,wire_classification,content_sha) "
        "SELECT item_id,3,taxonomy_id,'试验新版本',summary,scope_text,owner_label,author_account_id,declared_state,body,"
        f"wire_classification,UNHEX(REPEAT('ab',32)) FROM knowledge_version WHERE id={base};"
    )
    check(probe.query(f"SELECT v.version_no FROM release_card c JOIN knowledge_version v ON v.id=c.version_id WHERE c.item_id={base}") == "2",
          "Historic publication drifted")
    check(probe.query(
        "SELECT v.version_no FROM relation_version r JOIN knowledge_version v ON v.id=r.target_vid "
        f"WHERE r.type_code='VARIANT_OF' AND r.source_vid={shop}"
    ) == "2", "Exact relation rewrote baseline version")
    probe.query("START TRANSACTION; "
                f"UPDATE knowledge_version SET state='WITHDRAWN' WHERE id={base}; "
                "UPDATE policy_clock SET epoch=epoch+1 WHERE id=1; COMMIT;")
    check(exposed("EXPLORE") == 1 and exposed("FORMAL") == 1, "Withdrawn seed remained visible")
    check(probe.query(f"SELECT COUNT(*) FROM release_card WHERE manifest_id=1 AND version_id={base}") == "1", "History was deleted")


def verify_reads(probe, cards, edges, endpoints, preview_path):
    facets = probe.rows(
        "SELECT JSON_ARRAY(k.stable_id) FROM knowledge_item k JOIN knowledge_version v ON v.item_id=k.id "
        "WHERE EXISTS (SELECT 1 FROM version_facet f JOIN taxonomy_term t ON t.id=f.term_id WHERE f.version_id=v.id"
        " AND t.term_code IN ('terminal.merchant','terminal.ops'))"
        " AND EXISTS (SELECT 1 FROM version_facet f JOIN taxonomy_term t ON t.id=f.term_id WHERE f.version_id=v.id AND t.term_code='mode.marketplace')"
    )
    check(["cap.shop.qualification"] in facets and ["ux.order.list"] not in facets, "Multi-dimensional filter")
    check(probe.query("SELECT COUNT(*) FROM term_alias WHERE normalized_alias='ctr'") == "1", "Alias lookup")
    hits = probe.rows(
        "SELECT JSON_ARRAY(k.stable_id) FROM search_document s JOIN knowledge_version v ON v.id=s.version_id "
        "JOIN knowledge_item k ON k.id=v.item_id WHERE MATCH(s.title,s.search_text) AGAINST('店铺资质审核' IN BOOLEAN MODE)"
    )
    check(["cap.shop.qualification"] in hits, "Chinese full-text retrieval")
    mixed = probe.rows("SELECT JSON_ARRAY(version_id) FROM search_document "
                       "WHERE MATCH(title,search_text) AGAINST('\"商品 SKU\"' IN BOOLEAN MODE)"
                       " UNION SELECT JSON_ARRAY(version_id) FROM search_document WHERE search_text LIKE '%SKU%'")
    check(bool(mixed), "Mixed search fallback")
    api = read(DESIGN / "openapi.draft.json")
    validate(api)
    spec = read(DESIGN / "ux-structured.draft.schema.json")
    Draft202012Validator.check_schema(spec)
    order = read(DESIGN / "verification/订单列表结构化示例.json")
    Draft202012Validator(spec).validate(order)
    field_keys = {f["key"] for f in order["fields"]}
    check(all(f["bindsTo"] in field_keys for f in order["filters"])
          and all(s["field"] in field_keys for s in order["sort"]), "Unresolved UX field reference")
    check(set(order["references"]) <= cards.keys(), "Unresolved UX knowledge reference")
    detail = None
    for relation_key, edge in edges.items():
        if edge["type"] != "VARIANT_OF":
            continue
        child, base = endpoints[relation_key]
        raw = cards[child]["body"]
        projected = raw.copy()
        provenance = {}
        for pointer in edge["inherit"]:
            name = pointer.split("/")[-1]
            check(name not in raw, "Inheritance overwrites authored content")
            projected[name] = cards[base]["body"][name]
            provenance[name] = base
        for pointer in edge["override"]:
            name = pointer.split("/")[-1]
            check(projected[name] == raw[name], "Override drift")
        if child != "ux.shop.list@2":
            continue
        check("layout" not in raw and projected["layout"] == cards[base]["body"]["layout"], "Projection not separated from raw")
        def view_ref(key):
            identifier, version = key.split("@")
            return dict(workspace="probe", id=identifier, version=int(version))
        detail = dict(summary=dict(ref=view_ref(child), type=cards[child]["type"], title=cards[child]["title"],
                                  summary=cards[child]["summary"], channel="EXPLORE", evidenceStatus="UNASSESSED",
                                  lifecycle="DRAFT", classification=dict(primaryDomain=cards[child]["classification"]["domain"], facets={})),
                      projectionVersion=1, bodySchema=1, viewStatus="COMPLETE", applicability="MATCH",
                      scope=cards[child]["scope"], representation="RESOLVED", relations=[],
                      release=dict(workspace="probe", channel="EXPLORE", sequence=1, selection="CURRENT", taxonomyVersion="seed-1"),
                      sections=[dict(key=key, label=key, format="TEXT", text=text,
                                     provenance=dict(kind="INHERITED" if key in provenance else "OWN",
                                                     ref=view_ref(provenance.get(key, child)), path=f"/body/{key}"))
                                for key, text in projected.items()], claims=[], references=[view_ref(base)])
    check(detail is not None, "Shop variant missing")
    Draft202012Validator({"$ref": "#/components/schemas/Detail", "components": api["components"]}).validate(detail)
    if preview_path:
        preview_path.write_text(json.dumps(detail, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--image", default="mysql:8.4.11", help="An installed official MySQL test image")
    parser.add_argument("--write-preview", type=Path, help="Optional response example output path")
    args = parser.parse_args()
    container = "bizatlas06-probe-" + uuid.uuid4().hex[:10]
    subprocess.run(["docker", "run", "-d", "--rm", "--name", container, "--network", "none",
                    "--tmpfs", "/var/lib/mysql:rw,size=768m", "-e", "MYSQL_ALLOW_EMPTY_PASSWORD=yes",
                    "-e", f"MYSQL_DATABASE={SCHEMA}", args.image, "--innodb-buffer-pool-size=64M",
                    "--ngram-token-size=2", "--innodb-ft-enable-stopword=ON"], check=True, capture_output=True)
    try:
        probe = MysqlProbe(container)
        deadline = time.monotonic() + 50
        while True:
            try:
                version = probe.query("SELECT VERSION()")
                break
            except subprocess.CalledProcessError:
                if time.monotonic() >= deadline:
                    raise
                time.sleep(1)
        probe.migrate()
        cards, registry, edges, endpoints, packs, ids = seed(probe)
        stored_cards, stored_edges, stored_endpoints = reconstruct(probe)
        check((stored_cards, stored_edges, stored_endpoints) == (cards, edges, endpoints), "Knowledge round-trip differs")
        check(dict(probe.rows("SELECT JSON_ARRAY(source_key,metadata) FROM source_record")) == registry,
              "Source metadata round-trip differs")
        verify_packages(probe, packs, endpoints)
        verify_reads(probe, stored_cards, stored_edges, stored_endpoints, args.write_preview)
        verify_visibility(probe, ids)
        print(f"PASS MySQL {version}: 34 tables, {len(cards)} cards, {len(edges)} relations, {len(registry)} sources; "
              "facets, Chinese/mixed search, variant/API projection, history and channel isolation.")
    except subprocess.CalledProcessError as error:
        raise RuntimeError(error.stderr or "Database command failed") from error
    finally:
        subprocess.run(["docker", "stop", container], check=False, capture_output=True)


if __name__ == "__main__":
    main()
