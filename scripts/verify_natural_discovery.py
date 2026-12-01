"""Compare fixed business questions against local, pinned assistant retrieval."""

import argparse
import csv
import json
import time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from urllib.parse import urlencode

from verify_business_tasks import ENVFILE, ROOT, exact, login, post, tasks

DOCS = ROOT / "docs/delivery/bizatlas-v1/business-acceptance"
ROLE = {"运营": "OPERATE", "产品": "DESIGN", "研发": "DEVELOP", "财务": "OPERATE"}


def corpus():
    originals = {row[0]: row for row in tasks()}
    for number, title, brief, primary, neighbors, _ in originals.values():
        yield number, "short", title, "LEARN", [primary]
        yield number, "brief", brief, "PLAN", [primary, *neighbors]
    extras = {
        "EX01": ["marketing.new-users", "marketing.task", "marketing.invite", "marketing.risk", "marketing.analysis"],
        "EX02": ["commercialization.cpc", "commercialization.cpm", "commercialization.cpa"],
        "EX03": ["ecommerce.store", "ecommerce.merchant"],
        "EX04": ["c-end.orders"],
    }
    with (DOCS / "natural-language.tsv").open(encoding="utf-8") as source:
        rows = csv.reader(source, delimiter="\t")
        next(rows)
        for number, role, prompt in rows:
            modules = extras.get(number) or [originals[number][3]]
            yield number, "natural", prompt, ROLE[role], modules


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--release", type=int, required=True)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--question-only", action="store_true")
    parser.add_argument("--business-receipts", type=Path, help="同期 30 题的正文与验收条款回查结果")
    args = parser.parse_args()
    cfg = dict(line.split("=", 1) for line in ENVFILE.read_text().splitlines() if "=" in line)
    old = json.loads((DOCS / "results-r52.json").read_text())
    proofs = {row["id"]: {ref for refs in row["evidence"].values() for ref in refs}
              for row in old["tasks"]}
    current = {}
    if args.business_receipts:
        evidence = json.loads(args.business_receipts.read_text())
        if evidence["release"] != args.release:
            parser.error("同期业务走查必须与本次检索发行一致")
        current = {row["id"]: {ref for matches in row["proof"].values() for ref in matches}
                   for row in evidence["tasks"]}
    analyses = {row["id"]: row for row in old["tasks"]}
    base = ROOT / "knowledge-data"
    release = next(row for row in json.loads((base / "releases.json").read_text()) if row["sequence"] == args.release)
    catalog = json.loads((base / release["catalog"]).read_text())
    memberships = {m["key"].removeprefix("module."): set(m["refs"])
                   for topic in catalog["topics"].values() for group in topic["moduleGroups"] for m in group["modules"]}

    def run(case):
        number, kind, prompt, task, expected = case
        client = login(cfg)
        params = {"release": args.release}
        if not args.question_only:
            params["q"] = prompt[:200]
        start = time.monotonic()
        answer = post(client, "/assistant/answers", "/assistant/answers?" + urlencode(params),
                      {"task": task, "question": prompt, "retrieveOnly": True, "allowExternal": False})
        millis = round((time.monotonic()-start)*1000)
        assert answer["release"]["sequence"] == args.release
        lookup = [exact(ref["ref"]) for ref in answer["knowledge"]]
        assert len(lookup) == len(set(lookup))
        ranks = [i+1 for i, ref in enumerate(lookup) if ref in proofs.get(number, ())]
        current_ranks = [i+1 for i, ref in enumerate(lookup) if ref in current.get(number, ())]
        found = [key for key in expected if memberships[key].intersection(lookup)]
        displayed = [item["key"].removeprefix("module.") for item in answer.get("modules", [])]
        return dict(id=number, kind=kind, query=prompt, task=task, modules=expected, covered=found, refs=lookup,
                    firstProof=min(ranks, default=None), currentProof=min(current_ranks, default=None),
                    displayedModules=displayed, inRelease=True, missingReason=answer["reason"],
                    missingOnR52=analyses.get(number, {}).get("businessProofGaps", []),
                    millis=millis, usage=answer.get("usage"))

    with ThreadPoolExecutor(max_workers=3) as pool:
        results = list(pool.map(run, corpus()))
    stats = {}
    for kind in ("short", "brief", "natural"):
        rows = [r for r in results if r["kind"] == kind]
        latency = sorted(r["millis"] for r in rows)
        stats[kind] = dict(cases=len(rows), anyModule=sum(bool(r["covered"]) for r in rows),
                           allModules=sum(r["covered"]==r["modules"] for r in rows),
                           firstProof=sum(r["firstProof"] is not None for r in rows),
                           meanReciprocalRank=round(sum(1/r["firstProof"] for r in rows if r["firstProof"])/len(rows), 3),
                           p95Millis=latency[(len(rows)*95+99)//100-1])
        if current:
            stats[kind]["withCurrentProof"] = sum(row["currentProof"] is not None for row in rows)
    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(json.dumps({"release": args.release, "stats": stats, "cases": results}, ensure_ascii=False, indent=2)+"\n")
    print(json.dumps(stats, ensure_ascii=False))


if __name__ == "__main__":
    main()
