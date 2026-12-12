"""Bind each human rule assessment to the displayed answer and its precise evidence."""

from copy import deepcopy
from importlib import import_module
from pathlib import Path
import sys
import unittest


sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
ledger = import_module("review-local-ai-rules")


class ReviewLocalRulesTest(unittest.TestCase):
    def setUp(self):
        self.cases = [{"id": "D01", "evidence": ["demo.flow@1"], "requiredPoints": ["触发条件", "回查"]}]
        self.rows = {"D01": {"policyEpoch": 83, "evidenceReadHttp": {"demo.flow@1": 200},
                             "expectedStatus": "ANSWERABLE",
                             "answer": {"status": "REFERENCES", "citations": {"demo.flow@1": 200},
                                        "supportedPoints": 1, "points": [{"text": "先回查原记录"}],
                                        "firstProgressMillis": 1}}}
        self.before = ledger.build_review("before", self.rows, self.cases, "rubric", 83)
        self.before["reviewer"] = "复核组"
        case = self.before["cases"]["D01"]
        case["unsupportedClaims"] = False
        case["rules"]["D01.1"] = {"outcome": "PARTIAL", "reason": "只写了回查动作"}
        case["rules"]["D01.2"] = {"outcome": "SATISFIED", "reason": "答案写明回查原记录"}

    def test_only_identical_answer_and_visibility_can_carry_assessment(self):
        current = deepcopy(self.rows)
        current["D01"]["answer"]["firstProgressMillis"] = 2
        unchanged = ledger.build_review("after", current, self.cases, "rubric", 83, self.before)
        self.assertTrue(unchanged["cases"]["D01"]["carriedForward"])
        self.assertEqual(self.before["cases"]["D01"]["rules"], unchanged["cases"]["D01"]["rules"])
        current["D01"]["answer"]["businessAnswer"] = {"sections": [{"text": "另须核对当前版本"}]}
        changed = ledger.build_review("after", current, self.cases, "rubric", 83, self.before)
        self.assertFalse(changed["cases"]["D01"]["carriedForward"])
        self.assertIsNone(changed["cases"]["D01"]["unsupportedClaims"])
        self.assertEqual({"UNTESTED"}, {rule["outcome"] for rule in changed["cases"]["D01"]["rules"].values()})
        current["D01"]["answer"].pop("businessAnswer")
        current["D01"]["evidenceReadHttp"]["demo.flow@1"] = 403
        denied = ledger.build_review("after", current, self.cases, "rubric", 83, self.before)
        self.assertFalse(denied["cases"]["D01"]["carriedForward"])

    def test_score_keeps_partial_missing_and_untested_separate(self):
        result = ledger.review_summary(self.before, "before", self.rows, self.cases, "rubric", 83)
        self.assertEqual({"SATISFIED": 1, "PARTIAL": 1, "MISSING": 0, "UNTESTED": 0}, result["ruleOutcomes"])
        self.assertEqual(0, result["completeAnswerCases"])
        review = ledger.build_review("after", self.rows, self.cases, "rubric", 83)
        self.assertEqual(2, ledger.review_summary(review, "after", self.rows, self.cases, "rubric", 83)["ruleOutcomes"]["UNTESTED"])
        review["cases"]["D01"]["rules"]["D01.1"] = {"outcome": "MISSING", "reason": "没有触发条件"}
        with self.assertRaisesRegex(ValueError, "实际复核人"):
            ledger.review_summary(review, "after", self.rows, self.cases, "rubric", 83)

    def test_complete_requires_reviewed_provable_answer_without_unsupported_claim(self):
        case = self.before["cases"]["D01"]
        case["rules"]["D01.1"]["outcome"] = "SATISFIED"
        result = ledger.review_summary(self.before, "before", self.rows, self.cases, "rubric", 83)
        self.assertEqual(["D01"], result["completeCaseIds"])
        case["unsupportedClaims"] = True
        result = ledger.review_summary(self.before, "before", self.rows, self.cases, "rubric", 83)
        self.assertEqual([], result["completeCaseIds"])
        with self.assertRaisesRegex(ValueError, "回执摘要"):
            ledger.review_summary(self.before, "unrelated", self.rows, self.cases, "rubric", 83)
        self.rows["D01"]["answer"]["points"][0]["text"] = "改动后答复"
        with self.assertRaisesRegex(ValueError, "评分输入"):
            ledger.review_summary(self.before, "before", self.rows, self.cases, "rubric", 83)


if __name__ == "__main__":
    unittest.main()
