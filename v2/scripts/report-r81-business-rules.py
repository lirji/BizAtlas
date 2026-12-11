"""Track R81 business rule review by frozen rule ID and evidence class."""

import argparse
from collections import Counter
from hashlib import sha256
from importlib import import_module
import json
from pathlib import Path
import re


development = import_module("evaluate-ai-development")
PILOT_OUTCOMES = {"未测": None, "满足（同构构拟题）": "SATISFIED"}
PROVIDER_REPLAY = "HISTORICAL_PROVIDER_REPLAY"
LOCAL_DETERMINISTIC = "LOCAL_DETERMINISTIC"
REVIEW_BASES = ("CONTROLLED", "REAL_PROVIDER", PROVIDER_REPLAY, LOCAL_DETERMINISTIC)
PROVIDER_BASES = {"REAL_PROVIDER", PROVIDER_REPLAY}
REPLAY_BASES = {PROVIDER_REPLAY, LOCAL_DETERMINISTIC}
SHA256 = re.compile(r"[a-f0-9]{64}")


def rule_catalog(cases):
    """沿原题原顺序生成稳定规则编号，缺证题的补证规则单独计量。"""
    return {f"{case['id']}.{index}": {"caseId": case["id"], "criterion": point,
                                    "insufficientEvidence": not case["evidence"]}
            for case in cases for index, point in enumerate(case["requiredPoints"], 1)}


def attach_pilot(assessments, catalog, raw):
    """历史构拟结果保持独立类别，无法计入候选的生产回答或完整率。"""
    pilot = json.loads(raw)
    items = pilot["rules"]
    expected = [rule for rule, row in catalog.items() if not row["insufficientEvidence"]]
    if [item["ruleId"] for item in items] != expected or any(item["status"] not in PILOT_OUTCOMES for item in items):
        raise ValueError("历史构拟试验的条款编号或判定与原 99 条不符")
    if Counter(item["status"] for item in items) != pilot["counts"]:
        raise ValueError("历史试验摘要与逐条记录不一致")
    digest = sha256(raw).hexdigest()
    for item in items:
        if outcome := PILOT_OUTCOMES[item["status"]]:
            assessments[item["ruleId"]]["HISTORICAL_CONSTRUCTED"] = {"outcome": outcome, "receiptSha256": digest}


def attach_batch(assessments, replay_cases, catalog, batch, batch_sha, receipt, receipt_sha, cases, digest):
    rows = {row["id"]: row for row in development.receipt_rows(receipt, cases, digest)}
    reviewer = batch["reviewer"].strip()
    basis = batch["basis"]
    if (batch["corpusSha256"] != digest or batch["answerReceiptSha256"] != receipt_sha
            or not reviewer or basis not in REVIEW_BASES
            or (not batch["decisions"] and basis not in REPLAY_BASES)):
        raise ValueError("逐批评审须登记评审人、证据类别并绑定当前题集与助手回执")
    authorization_sha = batch.get("authorizationReceiptSha256", "")
    if basis in PROVIDER_BASES and not SHA256.fullmatch(authorization_sha):
        raise ValueError("真实模型评审须绑定有效外发授权回执摘要")
    if receipt["answer"] is None:
        raise ValueError("不能对只有检索的回执填写业务规则结果")
    for decision in batch["decisions"]:
        rule_id = decision["ruleId"]
        rule = catalog[rule_id]
        answer = rows[rule["caseId"]]["answer"]
        if not isinstance(answer, dict):
            raise ValueError(f"{rule_id} 的助手回合未测或缺失")
        outcome, references = decision["outcome"], decision["references"]
        note = decision["reason"].strip()
        if (basis in assessments[rule_id] or outcome not in development.REVIEW_OUTCOMES or not note
                or not isinstance(references, list) or len(references) != len(set(references))
                or not all(answer["citations"].get(ref) == 200 for ref in references)):
            raise ValueError(f"{rule_id} 的评审重复、判定缺失或引用未在该回合精确回读")
        if basis in PROVIDER_BASES:
            # 历史调用可能被回放门禁拦截。仍核对原用量，但绝不登记为新生成通过。
            model = ((answer["model"] or answer.get("attemptedModelUsage"))
                     if basis == PROVIDER_REPLAY else answer["model"]) or {}
            if (model.get("provider") not in {"openai", "deepseek"} or not model.get("model")
                    or model.get("currency") != "USD" or model.get("estimatedCost") is None
                    or not all(type(model.get(key)) is int and model[key] > 0 for key in ("inputTokens", "outputTokens"))):
                raise ValueError(f"{rule_id} 缺少实际生成的供应商用量回执")
        if outcome == "SATISFIED":
            valid = answer_present(answer, rule["insufficientEvidence"], basis)
            if not rule["insufficientEvidence"]:
                valid = valid and bool(references)
            if not valid:
                raise ValueError(f"{rule_id} 的通过判定缺少可评分的答复或补证状态")
        assessments[rule_id][basis] = {"outcome": outcome, "reviewer": reviewer, "references": references,
                                      "reason": note, "receiptSha256": receipt_sha, "reviewBatchSha256": batch_sha}
        if basis in PROVIDER_BASES:
            assessments[rule_id][basis]["authorizationReceiptSha256"] = authorization_sha
    if basis in REPLAY_BASES:
        attach_replay_cases(replay_cases, assessments, rows, cases, batch, batch_sha)


def attach_replay_cases(result, assessments, rows, cases, batch, batch_sha):
    """复评按整题绑定一份回执及一批人工审阅，禁止跨答复拼出完整答案。"""
    basis = batch["basis"]
    expected = {case["id"]: case for case in cases}
    reviewed_cases = set()
    for review in batch["caseReviews"]:
        case_id = review["caseId"]
        case = expected[case_id]
        answer = rows[case_id]["answer"]
        rules = [assessments[f"{case_id}.{i}"].get(basis) for i in range(1, len(case["requiredPoints"]) + 1)]
        if case_id in result:
            raise ValueError(f"{case_id} 的回放整题重复评审")
        reviewed_cases.add(case_id)
        blocked = review.get("blockedReason")
        if blocked is not None:
            if not isinstance(blocked, str) or not blocked.strip() or any(rules):
                raise ValueError(f"{case_id} 的未测判定需要明确原因，且该口径不能已有规则评审")
            result[case_id] = {"basis": basis, "status": "UNTESTED", "reason": blocked.strip()}
            continue
        source = review.get("sourceReceiptSha256", "")
        if (not all(rule and rule["reviewBatchSha256"] == batch_sha for rule in rules)
                or not SHA256.fullmatch(source)
                or type(review.get("unsupportedClaims")) is not bool):
            raise ValueError(f"{case_id} 缺少原回执摘要或本回合同一批的完整规则评审")
        if basis == LOCAL_DETERMINISTIC and (answer["model"] or answer.get("attemptedModelUsage")):
            raise ValueError(f"{case_id} 的本地确定性评审不能使用模型用量")
        valid = answer_present(answer, case["expectedStatus"] == "INSUFFICIENT_EVIDENCE", basis)
        # 算例回退后可复核独立答点，但沿完整答复口径保留部分通过状态。
        complete = (valid and answer.get("fallbackReason") != development.PARTIAL_ANSWER_FALLBACK
                    and not review["unsupportedClaims"]
                    and all(value == 200 for value in answer["citations"].values())
                    and all(rule["outcome"] == "SATISFIED" for rule in rules))
        result[case_id] = {"basis": basis, "status": "COMPLETE" if complete else "INCOMPLETE",
                           "sourceReceiptSha256": source, "unsupportedClaims": review["unsupportedClaims"]}
    if not reviewed_cases or not {rule["ruleId"].rsplit(".", 1)[0] for rule in batch["decisions"]} <= reviewed_cases:
        raise ValueError("回放规则必须归属同批的整题评审")


def answer_present(answer, insufficient, basis):
    if insufficient:
        return answer["status"] == "INSUFFICIENT_EVIDENCE" and not answer["citations"]
    if answer["status"] in {"ERROR", "INSUFFICIENT_EVIDENCE"}:
        return False
    if basis == LOCAL_DETERMINISTIC:
        # 本地确定性通过需要独立工具结果。只有摘录的回合不能计入该口径。
        return development.has_business_answer({**answer, "points": []})
    return development.has_business_answer(answer)


def replay_progress(cases, reviews, business, missing_evidence):
    """原开发集的可答题和缺证题各自计分，未测仍保留在分母内。"""
    result = {}
    for name, expected in (("answerable", "ANSWERABLE"), ("insufficientEvidence", "INSUFFICIENT_EVIDENCE")):
        rows = [reviews.get(case["id"], {}) for case in cases if case["expectedStatus"] == expected]
        basis_counts = Counter(row["basis"] for row in rows if row.get("status") == "COMPLETE")
        result[name] = {"denominator": len(rows), "complete": sum(basis_counts.values()),
                        "completeByBasis": dict(basis_counts),
                        "untested": sum(row.get("status", "UNTESTED") == "UNTESTED" for row in rows)}
    for name, rules in (("businessRules", business), ("missingEvidenceCriteria", missing_evidence)):
        outcomes = Counter(rule["assessments"][reviews[rule["caseId"]]["basis"]]["outcome"] for rule in rules
                           if reviews.get(rule["caseId"], {}).get("status") in {"COMPLETE", "INCOMPLETE"})
        tested = sum(outcomes.values())
        result[name] = {"denominator": len(rules), "tested": tested, "passed": outcomes["SATISFIED"],
                        "incorrect": outcomes["INCORRECT"], "missing": outcomes["MISSING"],
                        "untested": len(rules) - tested}
    return {**result, "cases": reviews}


def tally(rules):
    result = {}
    for basis in ("HISTORICAL_CONSTRUCTED", *REVIEW_BASES):
        outcomes = Counter(rule["assessments"][basis]["outcome"] for rule in rules if basis in rule["assessments"])
        result[basis] = {"tested": sum(outcomes.values()), "passed": outcomes["SATISFIED"],
                         "incorrect": outcomes["INCORRECT"], "missing": outcomes["MISSING"],
                         "untested": len(rules) - sum(outcomes.values())}
    result["untestedAcrossAllBases"] = sum(not rule["assessments"] for rule in rules)
    return result


def summarize(cases, digest, *, pilot=None, receipts=(), batches=()):
    catalog = rule_catalog(cases)
    assessments = {rule: {} for rule in catalog}
    replay_cases = {}
    if pilot is not None:
        attach_pilot(assessments, catalog, pilot)
    observed = {sha256(raw).hexdigest(): json.loads(raw) for raw in receipts}
    for raw in batches:
        batch = json.loads(raw)
        receipt_sha = batch["answerReceiptSha256"]
        if receipt_sha not in observed:
            raise ValueError("规则批次所绑定的助手回执未提供")
        attach_batch(assessments, replay_cases, catalog, batch, sha256(raw).hexdigest(),
                     observed[receipt_sha], receipt_sha, cases, digest)
    rules = [{"ruleId": rule_id, **rule, "assessments": assessments[rule_id]} for rule_id, rule in catalog.items()]
    business = [rule for rule in rules if not rule["insufficientEvidence"]]
    missing_evidence = [rule for rule in rules if rule["insufficientEvidence"]]
    summary = {"release": development.RELEASE, "corpusSha256": digest, "businessRules": len(business),
               "insufficientEvidenceCriteria": len(missing_evidence),
               "businessRuleProgress": tally(business), "insufficientEvidenceProgress": tally(missing_evidence),
               "rules": rules}
    if replay_cases:
        summary["historicalReplay"] = replay_progress(cases, replay_cases, business, missing_evidence)
    return summary


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--pilot-rule-receipt", type=Path, help="历史构拟试验的逐条规则回执")
    parser.add_argument("--answer-receipt", type=Path, action="append", default=[],
                        help="各评审批次绑定的开发助手回执，可重复指定")
    parser.add_argument("--review-batch", type=Path, action="append", default=[],
                        help="包含 corpusSha256、answerReceiptSha256、basis、reviewer 与逐条 decisions 的人工评审")
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    if bool(args.review_batch) != bool(args.answer_receipt):
        parser.error("助手回执与本批人工评审须同时传入")
    try:
        cases, digest = development.load_cases(development.DEFAULT_CORPUS)
        report = summarize(cases, digest, pilot=args.pilot_rule_receipt.read_bytes() if args.pilot_rule_receipt else None,
                           receipts=[receipt.read_bytes() for receipt in args.answer_receipt],
                           batches=[batch.read_bytes() for batch in args.review_batch])
        development.save(args.output, report)
    except (AttributeError, TypeError, KeyError, ValueError, OSError) as invalid:
        parser.error(str(invalid))


if __name__ == "__main__":
    main()
