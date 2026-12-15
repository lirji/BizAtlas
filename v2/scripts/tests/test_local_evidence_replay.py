"""隔离问答对照的版本、选卡和模型输出边界。"""
from importlib import import_module
from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
retrieval = import_module("evaluate-local-retrieval")
synthesis = import_module("evaluate-local-synthesis")


class EvidenceReplayTest(unittest.TestCase):
    def test_only_fill_missing_roles_and_retain_existing_decision_evidence(self):
        original = ["scn.shop.open@1", "rule.shop.open@1", "check.shop.open@1", "metric.shop.open@2"]
        ranking = ["rule.shop.other@2", "flow.shop.open@3"]
        self.assertEqual([original[0], original[1], original[3], ranking[1]], retrieval.select(ranking, original))
        self.assertEqual([], retrieval.select(ranking, []))
        self.assertEqual(original, retrieval.select(["case.x@1"] * 10 + ranking, original))

    def test_rank_fusion_keeps_exact_versions_and_deduplicates_within_source(self):
        self.assertEqual(["rule.x@2", "rule.x@1"],
                         retrieval.fuse(["rule.x@1", "rule.x@1", "rule.x@2"], ["rule.x@2"]))
        with self.assertRaises(ValueError):
            retrieval.exact({"reference": {"sequence": 82, "knowledgeId": "rule.x", "version": 1}})

    def test_model_can_only_select_applicable_original_sentences(self):
        items = [{"ref": "flow.x@2", "quote": "按原单退回。"}]
        for text in ("[-1]", "[0]", "[2]", "[true]", '["1"]', "任意结论", "[1,1,1,1,1,1,1,1,1,1,1]"):
            result = synthesis.compose({"text": text, "finishReason": "stop"}, items)
            self.assertEqual({"status": "INVALID_SELECTION"}, result)
        result = synthesis.compose({"text": "[1,1]", "finishReason": "stop"}, items)
        self.assertEqual(items, result["points"])
        self.assertEqual("INVALID_SELECTION", synthesis.compose({"text": "[1]", "finishReason": "length"}, items)["status"])
        self.assertEqual("INSUFFICIENT_EVIDENCE", synthesis.compose({"text": "[]", "finishReason": "stop"}, items)["status"])
