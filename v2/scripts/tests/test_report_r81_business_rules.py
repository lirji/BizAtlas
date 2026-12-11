"""Verify frozen rule coverage and staged assessments from actual answer receipts."""

from hashlib import sha256
from importlib import import_module
import json
from pathlib import Path
from subprocess import run
import sys
from tempfile import TemporaryDirectory
import unittest


sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
report = import_module("report-r81-business-rules")


def encoded(value):
    return json.dumps(value).encode()


class RuleProgressTest(unittest.TestCase):
    def setUp(self):
        self.cases, self.digest = report.development.load_cases(report.development.DEFAULT_CORPUS)
        self.catalog = report.rule_catalog(self.cases)
        self.refs = {case["id"]: case["evidence"] for case in self.cases}
        self.ref = self.refs["AI-R81-D06"][0]
        self.answer = {"status": "REFERENCES", "model": None, "citations": {self.ref: 200},
                       "points": [{"text": "核对具体退款基数"}], "supportedPoints": 1}

    def machine_receipt(self):
        return encoded({"corpusType": "DEVELOPMENT", "release": 81, "corpusSha256": self.digest,
                        "answer": {}, "cases": len(self.cases),
                        "queries": [{"id": case["id"], "answer": self.answer if case["id"] == "AI-R81-D06" else None}
                                    for case in self.cases]})

    def receipt_and_batch(self, basis="CONTROLLED"):
        receipt = self.machine_receipt()
        batch = {"corpusSha256": self.digest, "answerReceiptSha256": sha256(receipt).hexdigest(),
                 "reviewer": "回归评审", "basis": basis, "authorizationReceiptSha256": "a" * 64,
                 "decisions": [{"ruleId": "AI-R81-D06.2", "outcome": "SATISFIED",
                                "reason": "用成交分摊复算后，基数 75 元", "references": [self.ref]}]}
        return receipt, batch

    def test_historical_simulation_does_not_count_as_real_provider(self):
        items = [{"ruleId": key, "status": "满足（同构构拟题）" if key.startswith("AI-R81-D06.") else "未测"}
                 for key, rule in self.catalog.items() if not rule["insufficientEvidence"]]
        pilot = encoded({"rules": items, "counts": {"满足（同构构拟题）": 3, "未测": 96}})
        receipt, batch = self.receipt_and_batch()
        result = report.summarize(self.cases, self.digest, pilot=pilot, receipts=[receipt], batches=[encoded(batch)])
        business = result["businessRuleProgress"]
        self.assertEqual(99, result["businessRules"])
        self.assertEqual(6, result["insufficientEvidenceCriteria"])
        self.assertEqual(3, business["HISTORICAL_CONSTRUCTED"]["passed"])
        self.assertEqual(1, business["CONTROLLED"]["passed"])
        self.assertEqual(0, business["REAL_PROVIDER"]["tested"])
        self.assertEqual(96, business["untestedAcrossAllBases"])

    def test_review_rejects_unread_or_duplicate_results(self):
        receipt, batch = self.receipt_and_batch()
        with self.assertRaisesRegex(ValueError, "评审重复"):
            report.summarize(self.cases, self.digest, receipts=[receipt], batches=[encoded(batch), encoded(batch)])
        batch["decisions"][0]["references"] = ["different.rule@1"]
        with self.assertRaisesRegex(ValueError, "未在该回合精确回读"):
            report.summarize(self.cases, self.digest, receipts=[receipt], batches=[encoded(batch)])

    def test_command_loads_bound_receipt_and_review_batch(self):
        receipt, batch = self.receipt_and_batch()
        with TemporaryDirectory() as tmp:
            root = Path(tmp)
            receipt_path, batch_path, output_path = (root / name for name in ("answer.json", "batch.json", "summary.json"))
            receipt_path.write_bytes(receipt)
            batch_path.write_bytes(encoded(batch))
            run([sys.executable, report.__file__, "--answer-receipt", str(receipt_path),
                 "--review-batch", str(batch_path), "--output", str(output_path)], check=True)
            result = json.loads(output_path.read_bytes())
        self.assertEqual(1, result["businessRuleProgress"]["CONTROLLED"]["tested"])

    def test_provider_cannot_be_counted_from_local_deterministic_answer(self):
        receipt, batch = self.receipt_and_batch("REAL_PROVIDER")
        with self.assertRaisesRegex(ValueError, "供应商用量回执"):
            report.summarize(self.cases, self.digest, receipts=[receipt], batches=[encoded(batch)])

    def replay_batch(self, basis, outcome):
        receipt, batch = self.receipt_and_batch(basis)
        case_id = "AI-R81-D06"
        batch["caseReviews"] = [{"caseId": case_id, "sourceReceiptSha256": "b" * 64, "unsupportedClaims": False}]
        for rule_id, rule in self.catalog.items():
            if rule["caseId"] == case_id:
                decision = {"ruleId": rule_id, "outcome": outcome, "reason": "沿原条款核对完整回执",
                            "references": [self.ref] if outcome == "SATISFIED" else []}
                if rule_id == batch["decisions"][0]["ruleId"]:
                    batch["decisions"][0] = decision
                else:
                    batch["decisions"].append(decision)
        return receipt, batch

    def test_replay_of_real_usage_without_disclosed_answer_does_not_count_as_live(self):
        self.answer.update(status="RETRIEVAL_ONLY", points=[], supportedPoints=0, attemptedModelUsage={
            "provider": "openai", "model": "reviewed-model", "currency": "USD", "estimatedCost": 0.001,
            "inputTokens": 500, "outputTokens": 100})
        receipt, batch = self.replay_batch(report.PROVIDER_REPLAY, "MISSING")
        batch["caseReviews"].append({"caseId": "AI-R81-D05", "blockedReason": "原供应商结果待核"})
        result = report.summarize(self.cases, self.digest, receipts=[receipt], batches=[encoded(batch)])
        self.assertEqual(0, result["businessRuleProgress"]["REAL_PROVIDER"]["tested"])
        replay = result["historicalReplay"]
        self.assertEqual({"denominator": 99, "tested": 3, "passed": 0, "incorrect": 0, "missing": 3, "untested": 96},
                         replay["businessRules"])
        self.assertEqual({"denominator": 34, "complete": 0, "completeByBasis": {}, "untested": 33}, replay["answerable"])
        self.assertEqual("原供应商结果待核", replay["cases"]["AI-R81-D05"]["reason"])

    def test_complete_local_task_requires_all_rules_attributed_to_the_same_review(self):
        self.answer.update(points=[], supportedPoints=0, businessTools={"allocation": {"status": "VERIFIED"}})
        receipt, batch = self.replay_batch(report.LOCAL_DETERMINISTIC, "SATISFIED")
        result = report.summarize(self.cases, self.digest, receipts=[receipt], batches=[encoded(batch)])
        self.assertEqual({"denominator": 34, "complete": 1, "completeByBasis": {report.LOCAL_DETERMINISTIC: 1},
                          "untested": 33}, result["historicalReplay"]["answerable"])
        batch["decisions"].pop()
        with self.assertRaisesRegex(ValueError, "本回合同一批"):
            report.summarize(self.cases, self.digest, receipts=[receipt], batches=[encoded(batch)])

    def test_example_scope_fallback_can_pass_rules_but_stays_partial(self):
        self.answer.update(status="RETRIEVAL_ONLY", fallbackReason="EXAMPLE_SCOPE_MISMATCH", attemptedModelUsage={
            "provider": "openai", "model": "reviewed-model", "currency": "USD", "estimatedCost": 0.001,
            "inputTokens": 500, "outputTokens": 100})
        receipt, batch = self.replay_batch(report.PROVIDER_REPLAY, "SATISFIED")
        result = report.summarize(self.cases, self.digest, receipts=[receipt], batches=[encoded(batch)])
        replay = result["historicalReplay"]
        self.assertEqual(3, replay["businessRules"]["passed"])
        self.assertEqual("INCOMPLETE", replay["cases"]["AI-R81-D06"]["status"])

    def test_local_replay_cannot_pass_from_reference_points_alone(self):
        receipt, batch = self.replay_batch(report.LOCAL_DETERMINISTIC, "SATISFIED")
        with self.assertRaisesRegex(ValueError, "缺少可评分"):
            report.summarize(self.cases, self.digest, receipts=[receipt], batches=[encoded(batch)])

    def test_replay_unscored_case_cannot_also_supply_rules(self):
        self.answer.update(points=[], supportedPoints=0, businessTools={"allocation": {"status": "VERIFIED"}})
        receipt, batch = self.replay_batch(report.LOCAL_DETERMINISTIC, "SATISFIED")
        batch["caseReviews"][0] = {"caseId": "AI-R81-D06", "blockedReason": "材料不全"}
        with self.assertRaisesRegex(ValueError, "该口径不能已有规则评审"):
            report.summarize(self.cases, self.digest, receipts=[receipt], batches=[encoded(batch)])

    def test_measured_rule_cannot_pass_without_a_business_answer(self):
        self.answer.pop("points")
        receipt, batch = self.receipt_and_batch()
        with self.assertRaisesRegex(ValueError, "缺少可评分"):
            report.summarize(self.cases, self.digest, receipts=[receipt], batches=[encoded(batch)])


if __name__ == "__main__":
    unittest.main()
