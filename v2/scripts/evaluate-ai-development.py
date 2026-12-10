"""Measure BizAtlas R81 developer regression cases with an isolated local reader."""

import argparse
import base64
from decimal import Decimal
from hashlib import sha256
from importlib import import_module
import json
from math import ceil, log2
import os
from pathlib import Path
from time import monotonic
from urllib.error import HTTPError
from urllib.parse import urlsplit
from urllib.request import ProxyHandler, Request, build_opener

from reference_elasticsearch import NoRedirect


search = import_module("verify-global-search")
ROOT = Path(__file__).resolve().parents[2]
DEFAULT_CORPUS = ROOT / "docs/delivery/bizatlas-v2/ai-development-r81.json"
RELEASE = 81
MIN_CASES = 30
MAX_EVENT_BYTES = 256 * 1024
MAX_EVENTS = 24
REVIEW_OUTCOMES = frozenset({"SATISFIED", "INCORRECT", "MISSING"})
REMOTE_SCOPE_PREFIXES = ("assistant.model.", "search.embedding.", "search.rerank.")


def load_cases(path, root=ROOT):
    """核对冻结发行的卡片版本、审批条件和确定性公式，题面始终只作评测输入。"""
    raw = path.read_bytes()
    rows = json.loads(raw)
    if not isinstance(rows, list) or len(rows) < MIN_CASES:
        raise ValueError("开发集至少需要 30 道题")
    data = root / "knowledge-data"
    release = next(row for row in json.loads((data / "releases.json").read_bytes()) if row["sequence"] == RELEASE)
    actual = {f'{card["id"]}@{card["version"]}' for batch in release["batches"]
              for card in json.loads((data / batch / "batch.json").read_bytes())["cards"]}
    formula_definitions = json.loads((data / release["design"]["calculations"]).read_bytes())
    seen = set()
    for row in rows:
        if row["release"] != RELEASE or row["id"] in seen or not row["category"].strip() or not 0 < len(row["question"]) <= 128:
            raise ValueError("题目编号、领域、长度或发行不符")
        seen.add(row["id"])
        refs = row["evidence"]
        if (not isinstance(refs, list) or len(set(refs)) != len(refs)
                or not all(search.precise_reference(ref) and ref in actual for ref in refs)):
            raise ValueError(f"题目 {row['id']} 含非冻结 R81 精确引用")
        expect = "ANSWERABLE" if refs else "INSUFFICIENT_EVIDENCE"
        if row["expectedStatus"] != expect or not row["requiredPoints"] or not all(
            isinstance(point, str) and point.strip() for point in row["requiredPoints"]
        ):
            raise ValueError(f"题目 {row['id']} 缺少与预期相符的人工评分条款")
        if case := row.get("calculation"):
            definition = formula_definitions[case["reference"]]
            if (case["reference"] not in refs or case["label"] not in {f["label"] for f in definition["formulas"]}
                    or not set(case["facts"]) <= {fact["key"] for fact in definition["facts"]}
                    or not all(type(value) in (int, float) for value in case["facts"].values())):
                raise ValueError(f"题目 {row['id']} 公式或入参不属于冻结发行")
    return rows, sha256(raw).hexdigest()


def verify_local_token(token):
    """拒绝任何可调用外部助手、向量或重排的令牌。网关仍执行真实验签。"""
    if not token or not token.isascii() or any(char.isspace() for char in token):
        raise ValueError("缺少有效的本地开发评测令牌")
    try:
        payload = token.split(".")[1]
        claims = json.loads(base64.urlsafe_b64decode(payload + "=" * (-len(payload) % 4)))
        scopes = []
        for value in (claims.get("scope", ""), claims.get("scp", "")):
            if isinstance(value, str):
                scopes.extend(value.split())
            elif isinstance(value, list) and all(isinstance(scope, str) for scope in value):
                scopes.extend(value)
            else:
                raise ValueError("无效 scope")
    except (IndexError, AttributeError, ValueError) as invalid:
        raise ValueError("无法核对本地评测令牌用途") from invalid
    if any(scope.startswith(REMOTE_SCOPE_PREFIXES) or scope in {"assistant.model", "search.embedding", "search.rerank"}
           for scope in scopes):
        raise ValueError("开发评测只接受无外发模型、向量和重排作用域的令牌")


def p95(samples):
    if not samples:
        return None
    return sorted(samples)[ceil(0.95 * len(samples)) - 1]


def ranking_metrics(rows):
    """命中率衡量至少一条，Recall 衡量全部预期证据的召回比例。缺证题不计排序分母。"""
    judged = [row for row in rows if row["ranks"]]
    metrics = {"rankedCases": len(judged), "insufficientEvidenceCases": len(rows) - len(judged)}
    for limit in (4, 20):
        hits, recall, ndcg, mrr = [], [], [], []
        for row in judged:
            available = sorted(rank for rank in row["ranks"].values() if rank is not None and rank <= limit)
            ideal = sum(1 / log2(i + 1) for i in range(1, min(limit, len(row["ranks"])) + 1))
            hits.append(bool(available))
            recall.append(len(available) / len(row["ranks"]))
            ndcg.append(sum(1 / log2(rank + 1) for rank in available) / ideal)
            mrr.append(1 / available[0] if available else 0)
        metrics.update({f"hitAt{limit}": sum(hits), f"recallAt{limit}": mean(recall),
                        f"ndcgAt{limit}": mean(ndcg), f"mrrAt{limit}": mean(mrr)})
    return metrics


def mean(values):
    return round(sum(values) / len(values), 6) if values else None


def exact(reference, sequence):
    key, version = reference.get("knowledgeId"), reference.get("version")
    identifier = f"{key}@{version}"
    if (type(version) is not int or type(reference.get("sequence")) is not int or reference["sequence"] != sequence
            or not search.precise_reference(identifier)):
        raise ValueError("助手或公式回执使用了不同发行或无效引用")
    return identifier


def post_local(origin, token, path, data, accept="application/json"):
    client = build_opener(ProxyHandler({}), NoRedirect())
    request = Request(origin + path, data=json.dumps(data).encode("utf-8"),
                      headers={"Content-Type": "application/json", "Accept": accept, "Authorization": "Bearer " + token})
    return client.open(request, timeout=75)


def answer_stream(origin, token, question):
    """首响应以实际首条进度事件计，最终完成以最终回执计，两项均包括助手自己的取证。"""
    start = monotonic()
    path = f"/api/v2/assistant/reference/releases/{RELEASE}/answers/stream"
    event = ""
    first = None
    with post_local(origin, token, path, {"question": question}, "text/event-stream") as stream:
        if stream.headers.get_content_type() != "text/event-stream":
            raise ValueError("助手入口未返回 SSE")
        for _ in range(MAX_EVENTS * 4):
            line = stream.readline(MAX_EVENT_BYTES + 1)
            if len(line) > MAX_EVENT_BYTES or not line:
                raise ValueError("助手流超出行限制或缺少最终回执")
            if monotonic() - start > 75:
                raise ValueError("助手流超过评测时间预算")
            if line.startswith(b"event:"):
                event = line.partition(b":")[2].strip().decode("ascii")
            elif line.startswith(b"data:"):
                data = json.loads(line.partition(b":")[2].strip())
                elapsed = round((monotonic() - start) * 1000, 2)
                if event == "error":
                    return {"errorCode": data.get("code"),
                            "firstProgressMillis": first, "completionMillis": elapsed}, None
                if event == "progress" and first is None:
                    first = elapsed
                if event == "answer":
                    return {"firstProgressMillis": first, "completionMillis": elapsed}, data
    raise ValueError("助手流超过事件预算")


def inspect_answer(fetch, timing, answer):
    if answer is None:
        return {**timing, "status": "ERROR", "citations": {}, "supportedPoints": 0, "model": None}
    if type(answer.get("sequence")) is not int or answer["sequence"] != RELEASE:
        raise ValueError("助手回执与开发评测发行不一致")
    evidence = answer["evidence"]
    points = answer["points"]
    excerpts = {exact(item["reference"], RELEASE): item["excerpt"] for item in evidence}
    if len(excerpts) > 4 or len(excerpts) != len(evidence) or len(points) > 2:
        raise ValueError("助手回执的精确引用数量或重复状态无效")
    citations = {ref: search.evidence_read_status(fetch, RELEASE, ref) for ref in excerpts}
    supported = []
    for point in points:
        ref = exact(point["reference"], RELEASE)
        if (8 <= len(point["quote"]) <= 300 and point["text"].strip()
                and point["quote"] in excerpts.get(ref, "") and citations[ref] == 200):
            supported.append(ref)
    return {**timing, "status": answer["status"], "citations": citations, "supportedPoints": len(supported),
            "points": points, "businessTools": answer.get("businessTools"), "graph": answer.get("graph"),
            "model": answer.get("model")}


def calculation(origin, token, case):
    key, version = case["reference"].split("@")
    endpoint = f"/api/v2/assistant/reference/releases/{RELEASE}/calculations/{key}/{version}"
    with post_local(origin, token, endpoint, {"label": case["label"], "facts": case["facts"]}) as reply:
        raw = reply.read(MAX_EVENT_BYTES + 1)
    if len(raw) > MAX_EVENT_BYTES:
        raise ValueError("公式回执超出读取预算")
    result = json.loads(raw)
    outcome = result["calculation"]
    got = {"reference": exact(result["reference"], RELEASE), "unit": outcome.get("unit"), "value": outcome.get("value"),
           "label": result["label"], "status": outcome["status"]}
    return {"passed": all(got[name] == case[name] for name in got), "actual": got}


def measure(raw_cases, digest, fetch, origin=None, token=None):
    rows = []
    for case in raw_cases:
        start = monotonic()
        page = search.read_page(fetch, RELEASE, {"q": case["question"]})
        elapsed = round((monotonic() - start) * 1000, 2)
        references = case["evidence"]
        checked = {ref: search.evidence_read_status(fetch, RELEASE, ref) for ref in references}
        ranks = search.evidence_ranks(references, page.references)
        row = {"id": case["id"], "category": case["category"], "expectedStatus": case["expectedStatus"],
               "searchMillis": elapsed, "indexedCandidateRanks": ranks, "evidenceReadHttp": checked,
               "ranks": search.readable_ranks(ranks, checked), "firstFour": page.references[:4],
               "policyEpoch": page.policy_epoch,
               "manualReview": {"complete": None, "unsupportedClaims": None, "requiredPoints": [
                   {"criterion": point, "outcome": None} for point in case["requiredPoints"]
               ]}}
        if origin is not None:
            try:
                timing, answer = answer_stream(origin, token, case["question"])
                row["answer"] = inspect_answer(fetch, timing, answer)
            except HTTPError as error:
                with error:
                    row["answer"] = {"status": "ERROR", "http": error.code, "citations": {}, "model": None}
            if spec := case.get("calculation"):
                try:
                    row["calculation"] = calculation(origin, token, spec)
                except HTTPError as error:
                    with error:
                        row["calculation"] = {"passed": False, "http": error.code}
        rows.append(row)
    categories = {name: ranking_metrics([item for item in rows if item["category"] == name])
                  for name in sorted({row["category"] for row in rows})}
    return {"corpusType": "DEVELOPMENT", "release": RELEASE, "corpusSha256": digest, "cases": len(rows),
            "search": {**ranking_metrics(rows), "categories": categories, "p95Millis": p95([r["searchMillis"] for r in rows])},
            "answer": answer_summary(rows) if origin is not None else None, "queries": rows}


def answer_summary(rows):
    answers = [row["answer"] for row in rows]
    formulas = [row["calculation"] for row in rows if "calculation" in row]
    statuses = [status for answer in answers for status in answer["citations"].values()]
    usage = [answer["model"] for answer in answers if answer["model"]]
    usd = [Decimal(str(item["estimatedCost"])) for item in usage
           if item.get("currency") == "USD" and item.get("estimatedCost") is not None]
    return {"httpOrStreamErrors": sum(answer["status"] == "ERROR" for answer in answers),
            "retrievalOnly": sum(answer["status"] == "RETRIEVAL_ONLY" for answer in answers),
            "insufficientEvidence": sum(answer["status"] == "INSUFFICIENT_EVIDENCE" for answer in answers),
            "expectedInsufficientCases": sum(row["expectedStatus"] == "INSUFFICIENT_EVIDENCE" for row in rows),
            "insufficientStatusMatches": sum(row["expectedStatus"] == answer["status"] == "INSUFFICIENT_EVIDENCE"
                                             for row, answer in zip(rows, answers)),
            "exactCitationValidity": mean([status == 200 for status in statuses]),
            "checkedCitations": len(statuses), "calculationPass": sum(case["passed"] for case in formulas),
            "calculationCases": len(formulas), "completeAnswerRate": None, "semanticReview": "PENDING",
            "firstProgressP95Millis": p95([a["firstProgressMillis"] for a in answers if a.get("firstProgressMillis") is not None]),
            "completionP95Millis": p95([a["completionMillis"] for a in answers if a.get("completionMillis") is not None]),
            "reportedInputTokens": sum(item["inputTokens"] for item in usage),
            "reportedOutputTokens": sum(item["outputTokens"] for item in usage),
            "reportedEstimatedCostUsd": str(sum(usd)) if usd else None}


def finish_review(report, cases, digest, reviewer):
    """开发评审必须核对逐条业务判断，最终分数不能由引用命中自动推出。"""
    if (report.get("corpusType"), report.get("release"), report.get("corpusSha256")) != ("DEVELOPMENT", RELEASE, digest):
        raise ValueError("评审只接受同一冻结集的开发回执")
    rows = report["queries"]
    if [row["id"] for row in rows] != [case["id"] for case in cases] or report["answer"] is None:
        raise ValueError("人工评审必须覆盖完整开发集及实际助手回执")
    answerable_pass = []
    insufficient_pass = []
    for row, case in zip(rows, cases):
        review = row["manualReview"]
        points = review["requiredPoints"]
        if (row["expectedStatus"] != case["expectedStatus"] or [point["criterion"] for point in points] != case["requiredPoints"]
                or any(point["outcome"] not in REVIEW_OUTCOMES for point in points)
                or type(review.get("unsupportedClaims")) is not bool):
            raise ValueError(f"题目 {case['id']} 的人工判断尚未填全或规则表不符")
        answer = row["answer"]
        complete = (answer["status"] != "ERROR" and not review["unsupportedClaims"]
                    and (case["expectedStatus"] == "INSUFFICIENT_EVIDENCE" or bool(answer["citations"]))
                    and all(value == 200 for value in answer["citations"].values())
                    and all(point["outcome"] == "SATISFIED" for point in points))
        review["complete"] = complete
        if case["expectedStatus"] == "ANSWERABLE":
            answerable_pass.append(complete)
        else:
            insufficient_pass.append(complete)
    report["answer"].update(semanticReview="COMPLETED_DEVELOPMENT_REVIEW", reviewer=reviewer,
                            completeAnswerRate=mean(answerable_pass), completeAnswerCases=len(answerable_pass),
                            insufficientHandlingPass=sum(insufficient_pass), insufficientHandlingCases=len(insufficient_pass))
    return report


def save(path, report):
    fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(fd, "w", encoding="utf-8") as output:
        json.dump(report, output, ensure_ascii=False, indent=2)
        output.write("\n")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--corpus", type=Path, default=DEFAULT_CORPUS)
    parser.add_argument("--validate-only", action="store_true", help="只核对冻结 R81 题集，无须服务")
    parser.add_argument("--with-local-answers", action="store_true", help="加测本机助手 SSE 与确定性公式")
    parser.add_argument("--finalize-review", type=Path, help="汇总已逐题核对的开发评测回执")
    parser.add_argument("--reviewer", help="填写实际开发评审责任人")
    parser.add_argument("--gateway", default="http://127.0.0.1:18811")
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    try:
        rows, digest = load_cases(args.corpus)
        if args.validate_only:
            print(json.dumps({"corpusType": "DEVELOPMENT", "release": RELEASE, "cases": len(rows), "corpusSha256": digest}))
            return 0
        if args.output is None:
            parser.error("需要新的开发评测回执输出路径")
        if args.finalize_review:
            if not args.reviewer or not args.reviewer.strip() or args.with_local_answers:
                parser.error("人工汇总须登记实际评审人并使用已有回执")
            report = finish_review(json.loads(args.finalize_review.read_bytes()), rows, digest, args.reviewer.strip())
            save(args.output, report)
            print(json.dumps(report["answer"], ensure_ascii=False))
            return 0
        parsed = urlsplit(args.gateway)
        if (parsed.scheme != "http" or parsed.hostname != "127.0.0.1" or not parsed.port
                or parsed.path not in ("", "/") or parsed.username or parsed.password or parsed.query or parsed.fragment):
            raise ValueError("本地开发评测只接受回环网关")
        token = os.environ.get("BIZATLAS_V2_EVALUATION_BEARER", "")
        verify_local_token(token)
        origin = args.gateway.rstrip("/")
        fetch = search.release_check.gateway_reader(origin, token=token)
        report = measure(rows, digest, fetch, origin if args.with_local_answers else None, token)
        save(args.output, report)
        print(json.dumps({k: v for k, v in report.items() if k != "queries"}, ensure_ascii=False))
        answer = report["answer"]
        return int(answer is not None and (answer["httpOrStreamErrors"] > 0 or answer["calculationPass"] < answer["calculationCases"]))
    except (ValueError, KeyError, TypeError, HTTPError, OSError) as invalid:
        parser.error(str(invalid))


if __name__ == "__main__":
    raise SystemExit(main())
