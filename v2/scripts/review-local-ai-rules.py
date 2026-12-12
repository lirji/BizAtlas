"""Prepare or summarize a receipt-bound review of the frozen local business rules."""

import argparse
from collections import Counter
from hashlib import sha256
from importlib import import_module
import json
from pathlib import Path


development = import_module("evaluate-ai-development")
OUTCOMES = ("SATISFIED", "PARTIAL", "MISSING", "UNTESTED")
UNTESTED = {"outcome": "UNTESTED", "reason": "待逐条人工复核"}
TIMINGS = {"firstProgressMillis", "firstContentMillis", "completionMillis"}


def read_json(path):
    raw = path.read_bytes()
    return json.loads(raw), sha256(raw).hexdigest()


def content_hash(row):
    # 只有答复、工具、当前可见性或证据内容变化才触发重新评分。
    answer = {key: value for key, value in row["answer"].items() if key not in TIMINGS}
    inputs = {"policyEpoch": row["policyEpoch"], "expectedEvidenceVisibility": row["evidenceReadHttp"],
              "answer": answer, "calculation": row.get("calculation")}
    return sha256(json.dumps(inputs, ensure_ascii=False, sort_keys=True).encode()).hexdigest()


def local_rows(report, cases, digest, sequence):
    rows = development.receipt_rows(report, cases, digest, sequence=sequence)
    if report.get("answer") is None or any(
        not isinstance(row.get("answer"), dict) or row["answer"].get("model")
        or row["answer"].get("attemptedModelUsage") or row.get("policyEpoch") != sequence for row in rows
    ):
        raise ValueError("评分仅接受同一发行水位的完整本机评测回执")
    return {row["id"]: row for row in rows}


def case_rules(case):
    return [f"{case['id']}.{index}" for index in range(1, len(case["requiredPoints"]) + 1)]


def review_summary(review, receipt_sha, rows, cases, digest, sequence):
    if (review.get("corpusSha256"), review.get("answerReceiptSha256"), review.get("release")) != (
        digest, receipt_sha, sequence
    ):
        raise ValueError("评分台账须绑定当前题集、发行和原始答复回执摘要")
    if not isinstance(review.get("reviewer"), str):
        raise ValueError("评分台账须登记复核人字段")
    answerable = [case for case in cases if case["evidence"]]
    entries = review["cases"]
    if set(entries) != {case["id"] for case in answerable}:
        raise ValueError("评分台账须覆盖所有可答题，缺证题另计")
    counts = Counter({outcome: 0 for outcome in OUTCOMES})
    complete = []
    for case in answerable:
        case_id = case["id"]
        entry, row = entries[case_id], rows[case_id]
        answer = row["answer"]
        if (entry["reviewInputSha256"] != content_hash(row) or list(entry["rules"]) != case_rules(case)
                or (entry["unsupportedClaims"] is not None and type(entry["unsupportedClaims"]) is not bool)):
            raise ValueError(f"{case_id} 的评分输入、规则顺序或未支持主张状态不符")
        outcomes = []
        for rule in entry["rules"].values():
            outcome, reason = rule["outcome"], rule["reason"]
            if outcome not in OUTCOMES or not isinstance(reason, str) or not reason.strip():
                raise ValueError(f"{case_id} 的原规则须有明确判定和可复核理由")
            outcomes.append(outcome)
        if answer["status"] == "ERROR" and any(outcome != "UNTESTED" for outcome in outcomes):
            raise ValueError(f"{case_id} 缺少本机答复，规则须保留未测")
        counts.update(outcomes)
        if all(outcome == "SATISFIED" for outcome in outcomes) and entry["unsupportedClaims"] is False:
            if (answer["status"] not in {"ERROR", "INSUFFICIENT_EVIDENCE"}
                    and all(status == 200 for status in answer["citations"].values())
                    and answer.get("fallbackReason") != development.PARTIAL_ANSWER_FALLBACK
                    and development.has_business_answer(answer, sequence=sequence)):
                complete.append(case_id)
    if sum(counts.values()) - counts["UNTESTED"] and not review["reviewer"].strip():
        raise ValueError("已有业务规则评分须登记实际复核人")
    return {"ruleOutcomes": dict(counts), "rules": sum(counts.values()), "answerableCases": len(answerable),
            "completeAnswerCases": len(complete), "completeCaseIds": complete,
            "caseClaimChecksPending": sum(entry["unsupportedClaims"] is None for entry in entries.values()),
            "matchedInsufficientCases": sum(row["answer"]["status"] == "INSUFFICIENT_EVIDENCE"
                                           for row in rows.values() if row["expectedStatus"] == "INSUFFICIENT_EVIDENCE")}


def build_review(receipt_sha, rows, cases, digest, sequence, before=None):
    baseline_entries = before["cases"] if before else {}
    entries = {}
    for case in cases:
        if not case["evidence"]:
            continue
        case_id = case["id"]
        fingerprint = content_hash(rows[case_id])
        prior = baseline_entries.get(case_id)
        same = prior is not None and prior["reviewInputSha256"] == fingerprint
        entries[case_id] = {"reviewInputSha256": fingerprint,
                            "carriedForward": same,
                            "unsupportedClaims": prior["unsupportedClaims"] if same else None,
                            "rules": prior["rules"] if same else {rule: UNTESTED.copy() for rule in case_rules(case)}}
    result = {"corpusSha256": digest, "answerReceiptSha256": receipt_sha, "release": sequence,
              "reviewer": before["reviewer"] if before else "", "cases": entries}
    if before is not None:
        result["baselineAnswerReceiptSha256"] = before["answerReceiptSha256"]
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("receipt", type=Path)
    parser.add_argument("--corpus", type=Path, default=development.DEFAULT_CORPUS)
    parser.add_argument("--runtime-release", type=int, default=83)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--write-template", type=Path, help="生成新的私有逐条评分台账")
    mode.add_argument("--review", type=Path, help="核对和汇总已填写的评分台账")
    parser.add_argument("--baseline", type=Path)
    parser.add_argument("--baseline-review", type=Path)
    args = parser.parse_args()
    if bool(args.baseline) != bool(args.baseline_review) or (args.baseline and not args.write_template):
        parser.error("基线答复及其评分台账只可成对用于生成候选评分模板")
    try:
        cases, digest = development.load_cases(args.corpus)
        report, receipt_sha = read_json(args.receipt)
        rows = local_rows(report, cases, digest, args.runtime_release)
        if args.review:
            review, _ = read_json(args.review)
        else:
            previous = None
            if args.baseline is not None:
                baseline, baseline_sha = read_json(args.baseline)
                baseline_rows = local_rows(baseline, cases, digest, args.runtime_release)
                previous, _ = read_json(args.baseline_review)
                review_summary(previous, baseline_sha, baseline_rows, cases, digest, args.runtime_release)
            review = build_review(receipt_sha, rows, cases, digest, args.runtime_release, previous)
            development.save(args.write_template, review)
        summary = review_summary(review, receipt_sha, rows, cases, digest, args.runtime_release)
        print(json.dumps(summary, ensure_ascii=False))
        return 0
    except (AttributeError, KeyError, OSError, TypeError, ValueError) as error:
        parser.error(str(error))


if __name__ == "__main__":
    raise SystemExit(main())
