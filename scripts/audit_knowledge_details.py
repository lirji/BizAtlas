"""Compare the current or pinned exploration release with live knowledge detail API results."""
import argparse
import json
from collections import Counter
from pathlib import Path
from urllib.parse import quote

from verify_knowledge import DATA, load_seed, read, release_plans, validators
from verify_mvp import ENVFILE, Http


def audit(sequence):
    plan = next(plan for plan in release_plans() if plan["sequence"] == sequence)
    _, cards, edges = load_seed(validators(), plan)
    design = plan.get("design", {})
    reading = read(DATA / design["reading"]) if design.get("reading") else {}
    structured = read(DATA / design["structured"]) if design.get("structured") else {}
    expected_edges = {key: [] for key in cards}
    for key, edge in edges.items():
        for endpoint in (edge["source"], edge["target"]):
            expected_edges[endpoint].append((key, edge["source"], edge["target"], edge["reason"]))
    client = Http()
    env = dict(line.split("=", 1) for line in ENVFILE.read_text().splitlines())
    csrf = client.get("/session/csrf")
    client.call("POST", "/session", data={"username": "owner", "password": env["BIZATLAS_LOCAL_PASSWORD"]},
                headers={csrf["headerName"]: csrf["token"]})
    head = client.get("/home")["release"]["sequence"]
    rows = {}
    for exact, card in sorted(cards.items()):
        path = f"/knowledge/{quote(card['id'])}/versions/{card['version']}?release={sequence}"
        detail = client.get("/knowledge/{id}/versions/{version}", path)
        item = detail["summary"]
        actual_sections = {s["key"]: s["text"] if s["format"] == "TEXT" else s["value"]
                           for s in detail["sections"]}
        preview = detail.get("designExample")
        reasons = [edge["reason"] for edge in detail["relations"]]
        def edge_key(ref):
            return f"{ref['id']}@{ref['version']}"

        actual_edges = [(edge_key(edge["ref"]), edge_key(edge["source"]), edge_key(edge["target"]), edge["reason"])
                        for edge in detail["relations"]]
        own_body = {s["key"]: actual_sections[s["key"]] for s in detail["sections"]
                    if s["provenance"]["kind"] == "OWN"}
        matches_body = own_body == card["body"]
        if not matches_body:
            # 继承字段在解析视图可能带有 OVERRIDE 等来源，原始正文才是持久化对照。
            raw = client.get("/knowledge/{id}/versions/{version}", path + "&representation=RAW")
            matches_body = {s["key"]: s["text"] if s["format"] == "TEXT" else s["value"]
                            for s in raw["sections"]} == card["body"]
        prototype = preview.get("prototype", {}) if preview else {}
        rows[exact] = {
            "topic": card["classification"]["topic"], "type": card["type"], "title": card["title"],
            "release": detail["release"]["sequence"],
            "bodyChars": sum(len(value.strip()) for key, value in card["body"].items() if key != "level"),
            "sectionCount": len(actual_sections), "relations": len(reasons),
            "repeatRelationReason": len(set(reasons)) < len(reasons),
            "example": bool(detail.get("reading", {}).get("example")) if detail.get("reading") else False,
            "reading": bool(detail.get("reading")), "preview": bool(preview),
            "prototype": bool(prototype.get("steps")),
            "describedFields": sum(bool(field.get("description")) for field in (preview or {}).get("fields", [])),
            "flow": bool(detail.get("flowView")),
            "explainedFlowSteps": sum(bool(step.get("guide")) for step in (detail.get("flowView") or {}).get("steps", [])),
            "incomplete": detail["viewStatus"] == "INCOMPLETE",
            "inSync": (item["ref"]["id"] == card["id"] and item["ref"]["version"] == card["version"]
                       and item["title"] == card["title"] and detail["release"]["sequence"] == sequence
                       and detail.get("reading") == reading.get(exact)
                       and matches_body
                       and (exact not in structured or preview == structured[exact])
                       and Counter(actual_edges) == Counter(expected_edges[exact])),
        }
    return {"head": head, "release": sequence, "items": rows}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--release", type=int, default=release_plans()[-1]["sequence"])
    parser.add_argument("--out", type=Path, required=True)
    args = parser.parse_args()
    report = audit(args.release)
    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n")
    counts = Counter()
    for row in report["items"].values():
        counts.update(key for key in ("reading", "preview", "prototype", "flow", "inSync", "repeatRelationReason") if row[key])
        counts["short"] += row["bodyChars"] < 90
        counts["all"] += 1
    print(f"R{args.release}, head R{report['head']}: {dict(counts)}")
    if counts["inSync"] != counts["all"]:
        raise SystemExit("Some versioned detail responses differ from the exchange release")


if __name__ == "__main__":
    main()
