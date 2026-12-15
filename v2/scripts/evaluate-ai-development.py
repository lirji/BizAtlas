"""Measure frozen BizAtlas developer cases against an isolated release with a local reader."""

import argparse
import base64
from collections import Counter
from decimal import Decimal
from hashlib import sha256
from importlib import import_module
import json
from math import ceil, log2
import os
from pathlib import Path
import re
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
MAX_EVIDENCE = 4
# 普通业务问答允许十个可核对原句，其他模式可以返回更少。
MAX_ANSWER_POINTS = 10
ANSWER_POINT_KINDS = frozenset({"ACTION", "CONDITION", "EXCEPTION", "VERIFICATION"})
PARTIAL_ANSWER_FALLBACK = "EXAMPLE_SCOPE_MISMATCH"
REVIEW_OUTCOMES = frozenset({"SATISFIED", "INCORRECT", "MISSING"})
REMOTE_SCOPE_PREFIXES = ("assistant.model.", "search.embedding.", "search.rerank.")
REFUND_TRIAL_CASE = "AI-R81-D06"
REFUND_TRIAL_REFERENCE = "rule.coupon.line-allocation@1"
REFUND_TRIAL_KNOWN = {
    ("COUPON_ALLOCATION", 1): Decimal("10"),
    ("COUPON_ALLOCATION", 2): Decimal("15"),
    ("REFUND_BASE", 2): Decimal("75"),
}
REFUND_TRIAL_UNKNOWN = frozenset({("REFUND_DUE", None), ("ACTUAL_REFUND", None), ("CREDITED", None)})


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


def percentile(samples, ratio):
    if not samples:
        return None
    return sorted(samples)[ceil(ratio * len(samples)) - 1]


def p95(samples):
    return percentile(samples, 0.95)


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


def answer_stream(origin, token, question, *, sequence=RELEASE):
    """首响应以实际首条进度事件计，最终完成以最终回执计，两项均包括助手自己的取证。"""
    start = monotonic()
    path = f"/api/v2/assistant/reference/releases/{sequence}/answers/stream"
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
                elapsed = round((monotonic() - start) * 1000, 2)
                payload = line.partition(b":")[2].strip()
                # Spring 以纯文本发送阶段名，首响应只计有效进度事件抵达时间。
                if event == "progress" and first is None and payload:
                    first = elapsed
                if event in {"error", "answer"}:
                    data = json.loads(payload)
                    if not isinstance(data, dict):
                        raise ValueError("助手流的最终回执必须是 JSON 对象")
                    timing = {"firstProgressMillis": first, "completionMillis": elapsed}
                    if event == "error":
                        return {**timing, "errorCode": data.get("code")}, None
                    return timing, data
            elif not line.strip():
                event = ""
    raise ValueError("助手流超过事件预算")


def inspect_answer(fetch, timing, answer, *, sequence=RELEASE):
    if answer is None:
        return {**timing, "status": "ERROR", "citations": {}, "supportedPoints": 0, "model": None}
    if type(answer.get("sequence")) is not int or answer["sequence"] != sequence:
        raise ValueError("助手回执与开发评测发行不一致")
    evidence = answer["evidence"]
    points = answer.get("points", [])
    excerpts = {exact(item["reference"], sequence): item["excerpt"] for item in evidence}
    if len(excerpts) > MAX_EVIDENCE or len(excerpts) != len(evidence) or len(points) > MAX_ANSWER_POINTS:
        raise ValueError("助手回执的精确引用数量或重复状态无效")
    citations = {ref: search.evidence_read_status(fetch, sequence, ref) for ref in excerpts}
    supported = 0
    located = []
    for point in points:
        ref = exact(point["reference"], sequence)
        quote = point["quote"]
        excerpt = excerpts.get(ref, "")
        if point.get("kind") is not None and point["kind"] not in ANSWER_POINT_KINDS:
            raise ValueError("助手解读的业务类型不受支持")
        location = point.get("sourceLocation")
        location_valid = location is None or exact_quote_location(location, quote, excerpt)
        if location is not None:
            located.append(location_valid)
        if (8 <= len(quote) <= 300 and point["text"].strip()
                and quote in excerpt and location_valid and citations.get(ref) == 200):
            supported += 1
    return {**timing, "status": answer["status"], "citations": citations, "supportedPoints": supported,
            "excerptTruncated": {exact(item["reference"], sequence): item.get("truncated") for item in evidence},
            "checkedPointLocations": len(located), "validPointLocations": sum(located),
            "missingEvidence": answer.get("missingEvidence"), "fallbackReason": answer.get("fallbackReason"),
            "points": points, "businessTools": answer.get("businessTools"), "graph": answer.get("graph"),
            "model": answer.get("model"), "attemptedModelUsage": answer.get("attemptedModelUsage")}


def exact_quote_location(location, quote, excerpt):
    """按 Unicode 码点核对原句位置。摘要为权威索引输入摘要，引用回执只足以检查其格式。"""
    if not isinstance(location, dict):
        return False
    start, end = location.get("startCodePoint"), location.get("endCodePoint")
    digest = location.get("inputSha256")
    return (type(start) is int and type(end) is int and 0 <= start < end <= len(excerpt)
            and excerpt[start:end] == quote and isinstance(digest, str) and len(digest) == 64
            and all(char in "0123456789abcdef" for char in digest))


def calculation(origin, token, case, *, sequence=RELEASE):
    key, version = case["reference"].split("@")
    endpoint = f"/api/v2/assistant/reference/releases/{sequence}/calculations/{key}/{version}"
    with post_local(origin, token, endpoint, {"label": case["label"], "facts": case["facts"]}) as reply:
        raw = reply.read(MAX_EVENT_BYTES + 1)
    if len(raw) > MAX_EVENT_BYTES:
        raise ValueError("公式回执超出读取预算")
    result = json.loads(raw)
    outcome = result["calculation"]
    got = {"reference": exact(result["reference"], sequence), "unit": outcome.get("unit"), "value": outcome.get("value"),
           "label": result["label"], "status": outcome["status"]}
    return {"passed": all(got[name] == case[name] for name in got), "actual": got}


def refund_trial_regression(answer, *, sequence=RELEASE):
    """以原 D06 题复验金额类型，禁止把试算基数外推为支付或到账事实。"""
    trial = (answer.get("businessTools") or {}).get("refundTrial")
    if trial is None:
        return {"status": "NOT_OBSERVED", "checks": {}}
    reference = exact(trial["reference"], sequence) if trial.get("reference") else None
    known, unknown = {}, set()
    amounts = trial["amounts"]
    for row in amounts:
        key = row["type"], row.get("line")
        amount = row.get("amount")
        if (row["state"] == "CALCULATED" and row["currency"] == "CNY"
                and isinstance(amount, str) and re.fullmatch(r"[0-9]+(?:\.[0-9]+)?", amount)):
            known[key] = Decimal(amount)
        if row["state"] == "UNKNOWN" and row["currency"] == "CNY" and row.get("amount") is None:
            unknown.add(key)
    checks = {"typedTrial": trial["status"] == "CALCULATED" and known == REFUND_TRIAL_KNOWN
              and len(amounts) == len(known) + len(unknown),
              "unknownSettlement": unknown == REFUND_TRIAL_UNKNOWN,
              "exactCitation": reference == REFUND_TRIAL_REFERENCE and answer["citations"].get(reference) == 200,
              "conditionsProvided": bool(trial.get("conditionsToConfirm")), "noModelUse": answer["model"] is None
              and answer.get("attemptedModelUsage") is None}
    return {"status": "PASS" if all(checks.values()) else "FAIL", "checks": checks}



def measure(raw_cases, digest, fetch, origin=None, token=None, *, diagnostic_depth=None, evidence_fetch=None,
            sequence=RELEASE):
    exact_read = evidence_fetch or fetch
    rows = []
    for case in raw_cases:
        start = monotonic()
        query = {"q": case["question"]}
        page = search.read_page(fetch, sequence, query)
        elapsed = round((monotonic() - start) * 1000, 2)
        references = case["evidence"]
        checked = {ref: search.evidence_read_status(exact_read, sequence, ref) for ref in references}
        ranks = search.evidence_ranks(references, page.references)
        row = {"id": case["id"], "category": case["category"], "expectedStatus": case["expectedStatus"],
               "searchMillis": elapsed, "indexedCandidateRanks": ranks, "evidenceReadHttp": checked,
               "ranks": search.readable_ranks(ranks, checked), "firstFour": page.references[:4],
               "policyEpoch": page.policy_epoch, "authorizedTotal": page.total, "observedCandidates": len(page.references),
               "manualReview": {"complete": None, "unsupportedClaims": None, "requiredPoints": [
                   {"criterion": point, "outcome": None} for point in case["requiredPoints"]
               ]}}
        if diagnostic_depth is not None and references and any(rank is None for rank in ranks.values()):
            try:
                scanned = search.diagnostic_references(fetch, sequence, query, page, diagnostic_depth)
            except (HTTPError, ValueError) as invalid:
                if isinstance(invalid, HTTPError):
                    invalid.close()
                raise ValueError(f"题目 {case['id']} 的授权续页结果发生变化") from invalid
            row.update(observedCandidates=len(scanned), diagnosticRanks=search.evidence_ranks(references, scanned))
        if origin is not None:
            try:
                timing, answer = answer_stream(origin, token, case["question"], sequence=sequence)
                row["answer"] = inspect_answer(exact_read, timing, answer, sequence=sequence)
            except HTTPError as error:
                with error:
                    row["answer"] = {"status": "ERROR", "http": error.code, "citations": {}, "model": None}
            if case["id"] == REFUND_TRIAL_CASE:
                row["answer"]["refundTrialRegression"] = refund_trial_regression(row["answer"], sequence=sequence)
            if spec := case.get("calculation"):
                try:
                    row["calculation"] = calculation(origin, token, spec, sequence=sequence)
                except HTTPError as error:
                    with error:
                        row["calculation"] = {"passed": False, "http": error.code}
        rows.append(row)
    categories = {name: ranking_metrics([item for item in rows if item["category"] == name])
                  for name in sorted({row["category"] for row in rows})}
    samples = [row["searchMillis"] for row in rows]
    report = {"corpusType": "DEVELOPMENT", "release": sequence, "corpusSha256": digest, "cases": len(rows),
              "search": {**ranking_metrics(rows), "categories": categories, "p50Millis": percentile(samples, 0.50),
                         "p95Millis": p95(samples)},
              "runtime": {"entry": "loopback gateway with reader bearer", "clients": 1,
                          "searchTiming": "first authorized page", "diagnosticDepth": diagnostic_depth,
                          "exactReadEntry": "loopback authority" if evidence_fetch else "loopback gateway"},
              "answer": answer_summary(rows) if origin is not None else None, "queries": rows}
    return diagnose(report, raw_cases, digest, sequence=sequence)


def answer_summary(rows):
    answers = [row["answer"] for row in rows]
    formulas = [row["calculation"] for row in rows if "calculation" in row]
    statuses = [status for answer in answers for status in answer["citations"].values()]
    usage = [item for answer in answers if (item := answer["model"] or answer.get("attemptedModelUsage"))]
    expected_citations = [set(row["ranks"]) for row in rows if row["ranks"]]
    readable_citations = [{ref for ref, status in row["answer"]["citations"].items() if status == 200}
                          for row in rows if row["ranks"]]
    usd = [Decimal(str(item["estimatedCost"])) for item in usage
           if item.get("currency") == "USD" and item.get("estimatedCost") is not None]
    return {"httpOrStreamErrors": sum(answer["status"] == "ERROR" for answer in answers),
            "retrievalOnly": sum(answer["status"] == "RETRIEVAL_ONLY" for answer in answers),
            "generatedBusinessAnswers": sum(bool(answer.get("model") and answer.get("points")) for answer in answers),
            "insufficientEvidence": sum(answer["status"] == "INSUFFICIENT_EVIDENCE" for answer in answers),
            "expectedInsufficientCases": sum(row["expectedStatus"] == "INSUFFICIENT_EVIDENCE" for row in rows),
            "insufficientStatusMatches": sum(row["expectedStatus"] == answer["status"] == "INSUFFICIENT_EVIDENCE"
                                             for row, answer in zip(rows, answers)),
            "answerableCases": len(expected_citations),
            "answerableWithExpectedRef": sum(bool(expected & actual) for expected, actual in zip(expected_citations, readable_citations)),
            "allExpectedRefsFound": sum(expected <= actual for expected, actual in zip(expected_citations, readable_citations)),
            "fallbackReasons": dict(Counter(answer["fallbackReason"] for answer in answers if answer.get("fallbackReason"))),
            "exactCitationValidity": mean([status == 200 for status in statuses]),
            "checkedPointLocations": sum(answer.get("checkedPointLocations", 0) for answer in answers),
            "validPointLocations": sum(answer.get("validPointLocations", 0) for answer in answers),
            "checkedCitations": len(statuses), "calculationPass": sum(case["passed"] for case in formulas),
            "calculationCases": len(formulas),
            "refundTrialRegression": next((answer["refundTrialRegression"] for answer in answers
                                            if "refundTrialRegression" in answer), None),
            "completeAnswerRate": None, "semanticReview": "PENDING",
            "unscoredBusinessCriteria": sum(len(row["manualReview"]["requiredPoints"]) for row in rows if row["ranks"]),
            "firstProgressP95Millis": p95([a["firstProgressMillis"] for a in answers if a.get("firstProgressMillis") is not None]),
            "completionP95Millis": p95([a["completionMillis"] for a in answers if a.get("completionMillis") is not None]),
            "reportedInputTokens": sum(item["inputTokens"] for item in usage),
            "reportedOutputTokens": sum(item["outputTokens"] for item in usage),
            "reportedUsageReceipts": len(usage),
            "reportedFailedGenerationUsageReceipts": sum(bool(answer.get("attemptedModelUsage")) for answer in answers),
            "reportedEstimatedCostUsd": str(sum(usd)) if usd else None}


def receipt_rows(report, cases, digest, *, sequence=RELEASE):
    if (report.get("corpusType"), report.get("release"), report.get("corpusSha256")) != ("DEVELOPMENT", sequence, digest):
        raise ValueError("只接受同一冻结集的开发回执")
    rows = report["queries"]
    if report["cases"] != len(cases) or [row["id"] for row in rows] != [case["id"] for case in cases]:
        raise ValueError("开发回执须覆盖全部冻结题目及原顺序")
    return rows


def reference_state(rank, read_http, exhausted):
    if read_http == 403:
        return "EXACT_READ_FORBIDDEN"
    if read_http == 404:
        return "EXACT_READ_NOT_FOUND"
    if rank is None:
        return "ABSENT_FROM_AUTHORIZED_RESULTS" if exhausted else "OUTSIDE_OBSERVED_WINDOW"
    if rank <= 4:
        return "TOP_4"
    return "RANK_5_TO_20" if rank <= 20 else "RANK_AFTER_20"


def answer_stage(answer, ref, sequence):
    """只描述精确卡在回执中的位置。出现答点仍需人工确认是否覆盖业务规则。"""
    if answer["status"] == "ERROR":
        return "ANSWER_ERROR"
    if ref not in answer["citations"]:
        return "NOT_CITED"
    if answer["citations"][ref] != 200:
        return "CITATION_UNREADABLE"
    if "points" not in answer:
        return "POINTS_UNOBSERVED"
    if any(exact(point["reference"], sequence) == ref for point in answer["points"]):
        return "POINT_REFERENCED"
    return "CITED_WITHOUT_POINT"


def diagnose(report, cases, digest, *, sequence=RELEASE):
    """区分前排、续页、授权可见性与引用选择，不从候选窗口推断整库索引缺失。"""
    rows = receipt_rows(report, cases, digest, sequence=sequence)
    states = Counter()
    stages = {}
    truncation = Counter()
    for row, case in zip(rows, cases):
        expected = set(case["evidence"])
        ranks, reads = row["indexedCandidateRanks"], row["evidenceReadHttp"]
        observed = row.get("observedCandidates")
        if (row["expectedStatus"] != case["expectedStatus"] or row["category"] != case["category"]
                or any(set(table) != expected for table in (ranks, reads, row["ranks"]))
                or any(http not in (200, 403, 404) for http in reads.values())
                or row["ranks"] != search.readable_ranks(ranks, reads)
                or any(value is not None and (type(value) is not int or not 1 <= value <= search.PAGE_SIZE)
                       for value in ranks.values())):
            raise ValueError(f"题目 {case['id']} 的精确证据回执与计分口径不一致")
        scanned = row.get("diagnosticRanks", ranks)
        rank_limit = search.PAGE_SIZE if "diagnosticRanks" not in row else observed
        if (set(scanned) != expected
                or type(rank_limit) is not int or not 0 <= rank_limit <= search.MAX_DIAGNOSTIC_DEPTH
                or any(value is not None and (type(value) is not int or not 1 <= value <= rank_limit)
                       for value in scanned.values())
                or any((value if value is not None and value <= search.PAGE_SIZE else None) != ranks[ref]
                       for ref, value in scanned.items())):
            raise ValueError(f"题目 {case['id']} 的续页排名与首屏证据不一致")
        exhausted = observed is not None and observed == row.get("authorizedTotal")
        diagnosis = {"expectedEvidence": {
            ref: {"searchState": reference_state(scanned[ref], reads[ref], exhausted),
                  "observedRank": scanned[ref], "exactReadHttp": reads[ref]}
            for ref in case["evidence"]
        }}
        states.update(item["searchState"] for item in diagnosis["expectedEvidence"].values())
        if answer := row.get("answer"):
            for ref, item in diagnosis["expectedEvidence"].items():
                item["answerCitationReadHttp"] = answer["citations"].get(ref)
                stage = answer_stage(answer, ref, sequence)
                item["answerStage"] = stage
                stages.setdefault(item["searchState"], Counter())[stage] += 1
                if item["answerCitationReadHttp"] == 200:
                    cut = answer.get("excerptTruncated", {}).get(ref)
                    item["excerptTruncated"] = cut if type(cut) is bool else None
                    label = {True: "truncated", False: "notTruncated", None: "unknown"}
                    truncation[label[item["excerptTruncated"]]] += 1
            if not expected:
                diagnosis["insufficientEvidenceMatched"] = answer["status"] == "INSUFFICIENT_EVIDENCE"
        row["diagnosis"] = diagnosis
    report["search"]["referenceStates"] = dict(states)
    if stages:
        report["search"]["expectedReferenceFlow"] = {
            "bySearchState": {state: dict(counts) for state, counts in stages.items()},
            "readableCitedExcerpts": dict(truncation),
        }
    return report


def reference_changes(old_rows, new_rows):
    """逐题逐版本观察排名、引用与答点转移，避免净增量掩盖丢失。"""
    changes = []
    for old, new in zip(old_rows, new_rows):
        for ref, left in old["diagnosis"]["expectedEvidence"].items():
            right = new["diagnosis"]["expectedEvidence"][ref]
            if left != right:
                changes.append({"id": old["id"], "reference": ref, "before": left, "after": right})
    return changes


def answer_changes(old_rows, new_rows):
    """即使指定卡相同，相邻卡和选句也可能改变业务结论。只比较两端都能观察的字段。"""
    changes = []
    for old, new in zip(old_rows, new_rows):
        left, right = old.get("answer"), new.get("answer")
        if not left or not right:
            continue
        fields = [key for key in ("status", "citations", "points", "businessTools", "graph")
                  if key in left and key in right and left[key] != right[key]]
        if fields:
            changes.append({"id": old["id"], "fields": fields})
    return changes


def compare(before, after, cases, digest, *, sequence=RELEASE):
    """同题集的逐题对照保留两边运行条件，绝对延迟由原回执独立报告。"""
    for report in (before, after):
        diagnose(report, cases, digest, sequence=sequence)
    old_rows, new_rows = before["queries"], after["queries"]
    epochs = {row["policyEpoch"] for row in (*old_rows, *new_rows)}
    same_visibility = all(old["evidenceReadHttp"] == new["evidenceReadHttp"] for old, new in zip(old_rows, new_rows))
    old_metrics, new_metrics = ranking_metrics(old_rows), ranking_metrics(new_rows)
    same_policy = len(epochs) == 1 and all(type(epoch) is int and epoch > 0 for epoch in epochs)
    return {"sameRecordedPolicy": same_policy, "sameExpectedEvidenceVisibility": same_visibility,
            "baselineRuntime": before.get("runtime"), "candidateRuntime": after.get("runtime"),
            "baselineSearch": old_metrics, "candidateSearch": new_metrics,
            "baselineAnswer": before.get("answer"), "candidateAnswer": after.get("answer"),
            "referenceChanges": reference_changes(old_rows, new_rows) if same_policy and same_visibility else None,
            "answerChanges": answer_changes(old_rows, new_rows) if same_policy and same_visibility else None,
            "rankingDelta": {name: round(new_metrics[name] - old, 6) for name, old in old_metrics.items()
                             if old is not None and new_metrics[name] is not None
                             and name.startswith(("hitAt", "recallAt", "mrrAt", "ndcgAt"))}
            if same_policy and same_visibility else None,
            "queryChanges": [{"id": old["id"], "before": old["diagnosis"], "after": new["diagnosis"]}
                             for old, new in zip(old_rows, new_rows)]}


def attach_browser_answers(report, browser, cases, digest, *, sequence=RELEASE):
    """接入旧版正式只读浏览器回执，保留独立的非 SSE 运行口径。"""
    rows = receipt_rows(report, cases, digest, sequence=sequence)
    if (browser.get("corpusType"), browser.get("release"), browser.get("corpusSha256")) != (
            "DEVELOPMENT", sequence, digest) or report.get("answer") is not None or browser.get("modelCallsAuthorized") is not False:
        raise ValueError("只接入同题集、无模型授权的浏览器答案，当前回执须尚无助手结果")
    observed = browser["cases"]
    if [item["id"] for item in observed] != [case["id"] for case in cases]:
        raise ValueError("浏览器答案必须覆盖完整冻结题目及原顺序")
    for row, item, case in zip(rows, observed, cases):
        citations = {entry["ref"]: entry["readHttp"] for entry in item["evidence"]}
        if (item["expectedStatus"] != case["expectedStatus"] or item["expected"] != case["evidence"]
                or len(citations) != len(item["evidence"])
                or not all(search.precise_reference(ref) and http in (200, 403, 404) for ref, http in citations.items())):
            raise ValueError(f"题目 {case['id']} 的浏览器回执证据不符")
        row["answer"] = {"status": item["status"] if item["http"] == 200 else "ERROR", "http": item["http"],
                         "citations": citations, "model": None, "completionMillis": item["completionMillis"]}
    report["answer"] = {**answer_summary(rows), "entry": browser["endpoint"], "clients": browser["clients"]}


def finish_review(report, cases, digest, reviewer, *, sequence=RELEASE):
    """开发评审必须核对逐条业务判断，最终分数不能由引用命中自动推出。"""
    rows = receipt_rows(report, cases, digest, sequence=sequence)
    if report["answer"] is None:
        raise ValueError("人工评审必须覆盖完整开发集及实际助手回执")
    answerable_pass = []
    insufficient_pass = []
    criteria = Counter()
    insufficient_criteria = Counter()
    for row, case in zip(rows, cases):
        review = row["manualReview"]
        points = review["requiredPoints"]
        if (row["expectedStatus"] != case["expectedStatus"] or [point["criterion"] for point in points] != case["requiredPoints"]
                or any(point["outcome"] not in REVIEW_OUTCOMES for point in points)
                or type(review.get("unsupportedClaims")) is not bool):
            raise ValueError(f"题目 {case['id']} 的人工判断尚未填全或规则表不符")
        answer = row["answer"]
        insufficient = case["expectedStatus"] == "INSUFFICIENT_EVIDENCE"
        complete = (not review["unsupportedClaims"]
                    and (answer["status"] == "INSUFFICIENT_EVIDENCE" if insufficient else
                         answer["status"] not in {"ERROR", "INSUFFICIENT_EVIDENCE"}
                         and answer.get("fallbackReason") != PARTIAL_ANSWER_FALLBACK and has_business_answer(answer, sequence=sequence))
                    and all(value == 200 for value in answer["citations"].values())
                    and all(point["outcome"] == "SATISFIED" for point in points))
        review["complete"] = complete
        if case["expectedStatus"] == "ANSWERABLE":
            answerable_pass.append(complete)
            criteria.update(point["outcome"] for point in points)
        else:
            insufficient_pass.append(complete)
            insufficient_criteria.update(point["outcome"] for point in points)
    complete_generated = sum(
        row["manualReview"]["complete"] and bool(row["answer"].get("model") and row["answer"].get("points"))
        for row in report["queries"] if row["expectedStatus"] == "ANSWERABLE"
    )
    report["answer"].update(semanticReview="COMPLETED_DEVELOPMENT_REVIEW", reviewer=reviewer,
                            completeAnswerRate=mean(answerable_pass), completeAnswerCases=len(answerable_pass),
                            completeGeneratedAnswers=complete_generated,
                            completeDeterministicAnswers=sum(answerable_pass) - complete_generated,
                            insufficientHandlingPass=sum(insufficient_pass), insufficientHandlingCases=len(insufficient_pass),
                            unscoredBusinessCriteria=0,
                            businessCriteria=dict(criteria), insufficientCriteria=dict(insufficient_criteria))
    return report


def has_business_answer(answer, *, sequence=RELEASE):
    points = answer.get("points") or []
    if points and answer.get("supportedPoints") != len(points):
        return False
    tools = answer.get("businessTools") or {}
    graph = answer.get("graph") or {}
    return (bool(points)
            or any(tool and tool.get("status") == "VERIFIED" for tool in tools.values())
            or refund_trial_regression(answer, sequence=sequence)["status"] == "PASS"
            or graph.get("status") == "VERIFIED")


def save(path, report):
    fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(fd, "w", encoding="utf-8") as output:
        json.dump(report, output, ensure_ascii=False, indent=2)
        output.write("\n")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--corpus", type=Path, default=DEFAULT_CORPUS)
    parser.add_argument("--runtime-release", type=int, default=RELEASE,
                        help="运行发行号。始终保留冻结 R81 题面、精确证据和评分分母")
    offline = parser.add_mutually_exclusive_group()
    offline.add_argument("--validate-only", action="store_true", help="只核对冻结 R81 题集，无须服务")
    offline.add_argument("--finalize-review", type=Path, help="汇总已逐题核对的开发评测回执")
    offline.add_argument("--from-receipt", type=Path, help="离线诊断现有逐题搜索回执")
    parser.add_argument("--answer-receipt", type=Path, help="离线诊断时连入旧版浏览器助手回执")
    parser.add_argument("--compare-with", type=Path, help="离线诊断时按同一题集与旧版搜索回执对照")
    parser.add_argument("--with-local-answers", action="store_true", help="加测本机助手 SSE 与确定性公式")
    parser.add_argument("--reviewer", help="填写实际开发评审责任人")
    parser.add_argument("--diagnostic-depth", type=int, help="缺失预期证据时检查 21 至 500 条同角色授权候选")
    parser.add_argument("--gateway", default="http://127.0.0.1:18811")
    parser.add_argument("--authority", help="同一读者通过独立回环 Authority 回读精确引用")
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    sequence = args.runtime_release
    if sequence < 1 or (args.validate_only and sequence != RELEASE):
        parser.error("运行发行号须为正整数，离线校验只检查冻结题集原发行")
    if (args.compare_with or args.answer_receipt) and not args.from_receipt:
        parser.error("已有答案与基线回执仅在离线诊断中使用")
    if args.from_receipt or args.finalize_review or args.validate_only:
        if args.with_local_answers or args.diagnostic_depth is not None or args.authority:
            parser.error("离线模式不会重新调用助手或搜索续页")
    if args.diagnostic_depth is not None and not search.PAGE_SIZE < args.diagnostic_depth <= search.MAX_DIAGNOSTIC_DEPTH:
        parser.error("诊断深度须为 21 至 500 条")
    try:
        rows, digest = load_cases(args.corpus)
        if args.validate_only:
            print(json.dumps({"corpusType": "DEVELOPMENT", "release": RELEASE, "cases": len(rows), "corpusSha256": digest}))
            return 0
        if args.output is None:
            parser.error("需要新的开发评测回执输出路径")
        if args.finalize_review:
            if not args.reviewer or not args.reviewer.strip():
                parser.error("人工汇总须登记实际评审人并使用已有回执")
            report = finish_review(json.loads(args.finalize_review.read_bytes()), rows, digest, args.reviewer.strip(),
                                   sequence=sequence)
            save(args.output, report)
            print(json.dumps(report["answer"], ensure_ascii=False))
            return 0
        if args.from_receipt:
            raw = args.from_receipt.read_bytes()
            report = json.loads(raw)
            origins = {"searchReceiptSha256": sha256(raw).hexdigest()}
            if args.answer_receipt:
                browser = args.answer_receipt.read_bytes()
                attach_browser_answers(report, json.loads(browser), rows, digest, sequence=sequence)
                origins["answerReceiptSha256"] = sha256(browser).hexdigest()
            diagnose(report, rows, digest, sequence=sequence)
            report["inputReceipts"] = origins
            if args.compare_with:
                baseline = args.compare_with.read_bytes()
                report["comparison"] = compare(json.loads(baseline), report, rows, digest, sequence=sequence)
                origins["baselineReceiptSha256"] = sha256(baseline).hexdigest()
            save(args.output, report)
            print(json.dumps({key: report[key] for key in ("search", "answer")}, ensure_ascii=False))
            return 0
        parsed = urlsplit(args.gateway)
        if (parsed.scheme != "http" or parsed.hostname != "127.0.0.1" or not parsed.port
                or parsed.path not in ("", "/") or parsed.username or parsed.password or parsed.query or parsed.fragment):
            raise ValueError("本地开发评测只接受回环网关")
        token = os.environ.get("BIZATLAS_V2_EVALUATION_BEARER", "")
        verify_local_token(token)
        origin = args.gateway.rstrip("/")
        fetch = search.release_check.gateway_reader(origin, token=token)
        evidence_fetch = search.release_check.gateway_reader(args.authority.rstrip("/"), token=token) if args.authority else None
        report = measure(rows, digest, fetch, origin if args.with_local_answers else None, token,
                         diagnostic_depth=args.diagnostic_depth, evidence_fetch=evidence_fetch, sequence=sequence)
        save(args.output, report)
        print(json.dumps({k: v for k, v in report.items() if k != "queries"}, ensure_ascii=False))
        answer = report["answer"]
        return int(answer is not None and (answer["httpOrStreamErrors"] > 0
                   or answer["calculationPass"] < answer["calculationCases"]
                   or (answer.get("refundTrialRegression") or {}).get("status") == "FAIL"))
    except (ArithmeticError, ValueError, KeyError, TypeError, HTTPError, OSError) as invalid:
        parser.error(str(invalid))


if __name__ == "__main__":
    raise SystemExit(main())
