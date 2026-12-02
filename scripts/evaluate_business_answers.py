"""Run frozen business-answer tasks and resolve every cited card against the same release."""

import argparse
import hashlib
import json
import time
from pathlib import Path
from urllib.parse import urlencode

from verify_business_tasks import ENVFILE, exact, login, post


def run_case(client, case, external, retrieve_only):
    release = case["release"]
    query = [("release", release), *(("topic", topic) for topic in case.get("topics", []))]
    if case.get("search"):
        query.append(("q", case["search"]))
    route = "/assistant/answers"
    started = time.monotonic()
    answer = post(client, route, route + "?" + urlencode(query), {
        "question": case["question"],
        "task": case["task"],
        "allowExternal": external,
        "retrieveOnly": retrieve_only,
    })
    millis = round((time.monotonic() - started) * 1000)
    assert answer["release"]["sequence"] == release, answer["release"]
    references = {card["reference"]: card for card in answer["knowledge"]}
    used = {citation for finding in answer["findings"] for citation in finding["references"]}
    for key in sorted(used):
        ref = references[key]["ref"]
        detail = f"/knowledge/{ref['id']}/versions/{ref['version']}?release={release}"
        assert client.get("/knowledge/{id}/versions/{version}", detail)["summary"]["ref"] == ref
    known = {key: exact(card["ref"]) for key, card in references.items()}
    return {
        "id": case["id"], "release": release, "status": answer["status"], "reason": answer.get("reason"),
        "millis": millis, "usage": answer.get("usage"), "references": known, "exactCitations": sorted(used),
        "evidenceHits": sorted(set(known.values()) & set(case.get("evidence", []))),
        "modules": [module["key"] for module in answer["modules"]],
        "findings": answer["findings"], "rubric": case.get("rubric", []),
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--suite", type=Path, required=True)
    parser.add_argument("--out", type=Path, required=True)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--retrieve-only", action="store_true")
    mode.add_argument("--external", action="store_true", help="Send only explicitly marked public/constructed fixture questions")
    args = parser.parse_args()
    data = args.suite.read_bytes()
    cases = json.loads(data)
    if args.external and not all(case.get("publicFixture") is True for case in cases):
        parser.error("Every external test case must be explicitly marked publicFixture")
    config = dict(line.split("=", 1) for line in ENVFILE.read_text().splitlines() if "=" in line)
    client = login(config)
    transport = client.client.open
    client.client.open = lambda request, **kwargs: transport(request, timeout=110)
    model = client.get("/assistant/model")
    if not args.retrieve_only:
        assert model["availability"] == "CONFIGURED" and model["external"] is args.external, model
    results = {"suiteSHA256": hashlib.sha256(data).hexdigest(), "model": model["model"], "external": args.external, "cases": []}
    for case in cases:
        row = run_case(client, case, args.external, args.retrieve_only)
        results["cases"].append(row)
        args.out.write_text(json.dumps(results, ensure_ascii=False, indent=2) + "\n")
        print(row["id"], row["status"], len(row["evidenceHits"]), row["millis"], flush=True)


if __name__ == "__main__":
    main()
