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


search_verification = import_module("verify-global-search")


def cases(source, sequence):
    if source.suffix == ".tsv":
        with source.open(encoding="utf-8") as file:
            return [(row["id"], row["question"], set(row["proof_ids"].split(",")))
                    for row in csv.DictReader(file, delimiter="\t")]
    collection = json.loads(source.read_bytes())
    return [(row["id"], row["question"], set(row["evidence"])) for row in collection if row["release"] == sequence]


def evaluated(origin, token, sequence, examples, include_points=False, *, independent=False):
    client = build_opener(ProxyHandler({}), NoRedirect())
    read_detail = search_verification.release_check.gateway_reader(origin, token=token) if independent else None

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

    def precise(references, *, require_sequence=False):
        ids = []
        for row in references:
            exact = f'{row["knowledgeId"]}@{row["version"]}'
            if (not search_verification.precise_reference(exact) or type(row["version"]) is not int
                    or (require_sequence or "sequence" in row)
                    and (type(row.get("sequence")) is not int or row["sequence"] != sequence)):
                raise ValueError("响应包含无效精确引用或不同发行")
            ids.append(exact)
        if len(ids) != len(set(ids)):
            raise ValueError("响应包含重复引用")
        return ids

    def expected_hits(expected, references):
        actual = set(references) | {ref.split("@", 1)[0] for ref in references}
        return len(expected & actual)

    for key, question, expected in examples:
        search_path = f"/api/v2/search/reference/releases/{sequence}/knowledge?" + urlencode({"q": question, "limit": 4})
        search_status, search, search_millis = call(search_path)
        answer_path = f"/api/v2/assistant/reference/releases/{sequence}/answers"
        answer_status, answer, answer_millis = call(answer_path, {"question": question})
        for status, receipt in ((search_status, search), (answer_status, answer)):
            if status == 200 and (type(receipt.get("sequence")) is not int or receipt["sequence"] != sequence):
                raise ValueError("返回的发行与题集不符")
        found = precise(search.get("references", []))
        evidence = answer.get("evidence", [])
        selected = precise([row["reference"] for row in evidence], require_sequence=True)
        if len(found) > 4 or len(selected) > 4:
            raise ValueError("证据超过约定数量")
        points = answer.get("points", [])
        supported = [precise([row["reference"]], require_sequence=True)[0] for row in points]
        excerpts = dict(zip(selected, (row["excerpt"] for row in evidence)))
        if (len(points) > 2 or not set(supported) <= set(selected)
                or any(not point["text"].strip() or not 8 <= len(point["quote"]) <= 300
                       or point["quote"] not in excerpts[reference]
                       for reference, point in zip(supported, points))):
            raise ValueError("助手解读缺少对应的精确原文")
        diagnostics = {}
        readable = selected
        readable_at_three = selected[:3]
        if read_detail is not None:
            # 单次关键词搜索与显式精确引文是不同来源，独立评分以同角色回读正文为准。
            reads = {ref: search_verification.evidence_read_status(read_detail, sequence, ref) for ref in selected}
            readable = [ref for ref in selected if reads[ref] == 200]
            readable_at_three = [ref for ref in selected[:3] if reads[ref] == 200]
            points = [point for ref, point in zip(supported, points) if reads[ref] == 200]
            supported = [ref for ref in supported if reads[ref] == 200]
            diagnostics = {"selectedEvidenceReadHttp": reads,
                           "selectedOutsideKeywordResults": [ref for ref in selected if ref not in found]}
        yield {"id": key, "retrieved": found, "selected": selected, "expected": sorted(expected),
               "retrievedExpected": expected_hits(expected, found), "selectedExpected": expected_hits(expected, readable),
               "selectedExpectedAt3": expected_hits(expected, readable_at_three),
               "supportedAnswerPoints": supported, **diagnostics,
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
        try:
            frozen, digest = search_verification.independent_cases(options.corpus, options.sequence)
        except ValueError as invalid:
            parser.error(str(invalid))
        examples = [(row["id"], row["question"], set(row["evidence"])) for row in frozen]
    else:
        examples = cases(options.corpus, options.sequence)
        digest = hashlib.sha256(options.corpus.read_bytes()).hexdigest()
    if not examples or any(not expected for _, _, expected in examples):
        parser.error("题集需要包含预先确定的证据")
    try:
        rows = list(evaluated(options.origin.rstrip("/"), token, options.sequence, examples, options.include_answer_points,
                              independent=options.independent))
    except (OSError, KeyError, TypeError, ValueError) as invalid:
        parser.error(str(invalid))
    delays = sorted(row["answerMillis"] for row in rows)
    result = {"sequence": options.sequence, "corpusSha256": digest,
              "total": len(rows), "retrievalHitAt4": sum(row["retrievedExpected"] > 0 for row in rows),
              "answerEvidenceHitAt3": sum(row["selectedExpectedAt3"] > 0 for row in rows),
              "allExpectedSelected": sum(row["selectedExpected"] == len(row["expected"]) for row in rows),
              "answersWithSupportedPoints": sum(bool(row["supportedAnswerPoints"]) for row in rows),
              "httpErrors": sum(row["searchHttp"] != 200 or row["answerHttp"] != 200 for row in rows),
              "inputTokens": sum((row["model"] or {}).get("inputTokens") or 0 for row in rows),
              "outputTokens": sum((row["model"] or {}).get("outputTokens") or 0 for row in rows),
              "answerP95Millis": delays[(len(rows) * 95 + 99) // 100 - 1], "cases": rows}
    if options.independent:
        result["evidenceVerification"] = "EXACT_DETAIL_SAME_READER"
        # 即使调用方未手动调整 umask，也用 0600 保存独立题引用和可选的回答原文。
        output = os.fdopen(os.open(options.output, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), "w", encoding="utf-8")
    else:
        output = options.output.open("w", encoding="utf-8")
    with output:
        output.write(json.dumps(result, ensure_ascii=False, indent=2) + "\n")
    print(json.dumps({key: value for key, value in result.items() if key != "cases"}, ensure_ascii=False))
    if result["httpErrors"]:
        raise SystemExit(1)


if __name__ == "__main__":
    main()
