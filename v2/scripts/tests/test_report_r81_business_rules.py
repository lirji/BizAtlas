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

    def test_measured_rule_cannot_pass_without_a_business_answer(self):
        self.answer.pop("points")
        receipt, batch = self.receipt_and_batch()
        with self.assertRaisesRegex(ValueError, "缺少可评分"):
            report.summarize(self.cases, self.digest, receipts=[receipt], batches=[encoded(batch)])


if __name__ == "__main__":
    unittest.main()
