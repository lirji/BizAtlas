"""Evaluate exact evidence on fixed BizAtlas corpora through a running V2 gateway."""

import argparse
import csv
import hashlib
from importlib import import_module
import json
import os
import time
from pathlib import Path
from urllib.error import HTTPError
from urllib.parse import urlencode, urlsplit
from urllib.request import ProxyHandler, Request, build_opener

from reference_elasticsearch import NoRedirect


def cases(source, sequence):
    if source.suffix == ".tsv":
        with source.open(encoding="utf-8") as file:
            return [(row["id"], row["question"], set(row["proof_ids"].split(",")))
                    for row in csv.DictReader(file, delimiter="\t")]
    collection = json.loads(source.read_bytes())
    return [(row["id"], row["question"], set(row["evidence"])) for row in collection if row["release"] == sequence]


def evaluated(origin, token, sequence, examples, include_points=False):
    client = build_opener(ProxyHandler({}), NoRedirect())

    def call(path, body=None):
        headers = {"Authorization": "Bearer " + token, "Content-Type": "application/json"}
        request = Request(origin + path, headers=headers, data=None if body is None else json.dumps(body).encode())
        start = time.monotonic()
        try:
            with client.open(request, timeout=75) as reply:
                status, result = reply.status, json.load(reply)
        except HTTPError as error:
            with error:
                status, result = error.code, {}
        return status, result, round((time.monotonic() - start) * 1000)

    def precise(references):
        ids = [f'{row["knowledgeId"]}@{row["version"]}' for row in references]
        if len(ids) != len(set(ids)) or any(row.get("sequence", sequence) != sequence for row in references):
            raise ValueError("响应包含重复引用或不同发行")
        return ids

    def expected_hits(expected, references):
        actual = set(references) | {ref.split("@", 1)[0] for ref in references}
        return len(expected & actual)

    for key, question, expected in examples:
        search_path = f"/api/v2/search/reference/releases/{sequence}/knowledge?" + urlencode({"q": question, "limit": 4})
        search_status, search, search_millis = call(search_path)
        answer_path = f"/api/v2/assistant/reference/releases/{sequence}/answers"
        answer_status, answer, answer_millis = call(answer_path, {"question": question})
        if any(row.get("sequence", sequence) != sequence for row in (search, answer)):
            raise ValueError("返回的发行与题集不符")
        found = precise(search.get("references", []))
        evidence = answer.get("evidence", [])
        selected = precise([row["reference"] for row in evidence])
        if len(found) > 4 or len(selected) > 3 or not set(selected) <= set(found):
            raise ValueError("证据超过约定数量或引用超出检索候选")
        points = answer.get("points", [])
        supported = [precise([row["reference"]])[0] for row in points]
        excerpts = dict(zip(selected, (row["excerpt"] for row in evidence), strict=True))
        if (len(points) > 2 or not set(supported) <= set(selected)
                or any(point["reference"].get("sequence") != sequence
                       or not point["text"].strip() or not 8 <= len(point["quote"]) <= 300
                       or point["quote"] not in excerpts[reference]
                       for reference, point in zip(supported, points, strict=True))):
            raise ValueError("助手解读缺少对应的精确原文")
        yield {"id": key, "retrieved": found, "selected": selected, "expected": sorted(expected),
               "retrievedExpected": expected_hits(expected, found), "selectedExpected": expected_hits(expected, selected),
               "supportedAnswerPoints": supported,
               **({"answerPoints": points} if include_points else {}),
               "searchHttp": search_status, "answerHttp": answer_status, "status": answer.get("status"),
               "searchMillis": search_millis, "answerMillis": answer_millis, "model": answer.get("model")}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--sequence", type=int, required=True)
    parser.add_argument("--corpus", type=Path, required=True)
    parser.add_argument("--independent", action="store_true", help="要求逐题使用同一发行的精确知识版本")
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--origin", default="http://127.0.0.1:18811")
    parser.add_argument("--include-answer-points", action="store_true", help="保留供人工复核的实际解读与引用原文")
    options = parser.parse_args()
    parsed = urlsplit(options.origin)
    if (parsed.scheme != "http" or parsed.hostname != "127.0.0.1" or not parsed.port
            or parsed.username or parsed.password or parsed.path not in ("", "/") or parsed.query or parsed.fragment):
        parser.error("评估令牌只用于明确的回环网关地址")
    if options.independent and options.output.exists():
        parser.error("独立评估回执已存在，请使用新的输出路径")
    token = os.environ.get("BIZATLAS_V2_EVALUATION_BEARER", "")
    if not token or not token.isascii() or any(char.isspace() for char in token):
        parser.error("缺少有效的评估令牌")
    if options.independent:
        validate = import_module("verify-global-search").independent_cases
        try:
            frozen, digest = validate(options.corpus, options.sequence)
        except ValueError as invalid:
            parser.error(str(invalid))
        examples = [(row["id"], row["question"], set(row["evidence"])) for row in frozen]
    else:
        examples = cases(options.corpus, options.sequence)
        digest = hashlib.sha256(options.corpus.read_bytes()).hexdigest()
    if not examples or any(not expected for _, _, expected in examples):
        parser.error("题集需要包含预先确定的证据")
    rows = list(evaluated(options.origin.rstrip("/"), token, options.sequence, examples, options.include_answer_points))
    delays = sorted(row["answerMillis"] for row in rows)
    result = {"sequence": options.sequence, "corpusSha256": digest,
              "total": len(rows), "retrievalHitAt4": sum(row["retrievedExpected"] > 0 for row in rows),
              "answerEvidenceHitAt3": sum(row["selectedExpected"] > 0 for row in rows),
              "allExpectedSelected": sum(row["selectedExpected"] == len(row["expected"]) for row in rows),
              "answersWithSupportedPoints": sum(bool(row["supportedAnswerPoints"]) for row in rows),
              "httpErrors": sum(row["searchHttp"] != 200 or row["answerHttp"] != 200 for row in rows),
              "inputTokens": sum((row["model"] or {}).get("inputTokens") or 0 for row in rows),
              "outputTokens": sum((row["model"] or {}).get("outputTokens") or 0 for row in rows),
              "answerP95Millis": delays[(len(rows) * 95 + 99) // 100 - 1], "cases": rows}
    with options.output.open("x" if options.independent else "w", encoding="utf-8") as output:
        output.write(json.dumps(result, ensure_ascii=False, indent=2) + "\n")
    print(json.dumps({key: value for key, value in result.items() if key != "cases"}, ensure_ascii=False))
    if result["httpErrors"]:
        raise SystemExit(1)


if __name__ == "__main__":
    main()
