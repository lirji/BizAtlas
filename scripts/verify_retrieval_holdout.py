"""Compare a frozen, separately authored natural-language holdout through the local assistant."""

import argparse
import csv
import hashlib
import json
import time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from urllib.parse import urlencode

from verify_business_tasks import ENVFILE, ROOT, exact, login, post

CORPUS = ROOT / "docs/delivery/bizatlas-v1/business-acceptance/holdout-r56.tsv"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--release", type=int, required=True)
    parser.add_argument("--corpus", type=Path, default=CORPUS)
    parser.add_argument("--out", type=Path, required=True)
    args = parser.parse_args()
    config = dict(line.split("=", 1) for line in ENVFILE.read_text().splitlines() if "=" in line)
    with args.corpus.open(encoding="utf-8") as source:
        questions = list(csv.DictReader(source, delimiter="\t"))

    def run(question):
        client = login(config)
        path = "/assistant/answers"
        route = path + "?" + urlencode({"release": args.release})
        start = time.monotonic()
        answer = post(client, path, route, {"task": question["task"], "question": question["question"],
                                          "retrieveOnly": True, "allowExternal": False})
        took = round((time.monotonic() - start) * 1000)
        assert answer["release"]["sequence"] == args.release
        assert answer["status"] in {"RETRIEVAL_ONLY", "NO_MATCH"} and answer.get("usage") is None
        references = [card["ref"] for card in answer["knowledge"]]
        allowed = set(question["proof_ids"].split(","))
        ranks = [position for position, ref in enumerate(references, 1) if ref["id"] in allowed]
        if ranks:
            ref = references[ranks[0] - 1]
            target = f"/knowledge/{ref['id']}/versions/{ref['version']}?release={args.release}"
            assert client.get("/knowledge/{id}/versions/{version}", target)["sections"]
        modules = [module["key"] for module in answer["modules"]]
        return {"id": question["id"], "expectedModule": "module." + question["module"],
                "modules": modules, "refs": [exact(ref) for ref in references],
                "firstEvidenceRank": min(ranks, default=None), "millis": took}

    with ThreadPoolExecutor(max_workers=3) as pool:
        rows = list(pool.map(run, questions))
    latencies = sorted(row["millis"] for row in rows)
    result = {"release": args.release, "corpusSHA256": hashlib.sha256(args.corpus.read_bytes()).hexdigest(),
              "hits": sum(row["firstEvidenceRank"] is not None for row in rows), "total": len(rows),
              "p95Millis": latencies[(len(rows) * 95 + 99) // 100 - 1], "cases": rows}
    args.out.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n")
    print(args.release, result["hits"], result["total"], result["p95Millis"])


if __name__ == "__main__":
    main()
