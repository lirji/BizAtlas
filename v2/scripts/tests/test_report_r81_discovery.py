"""Exact queries, unvectorized evidence and provenance stay independently testable."""

from importlib import import_module
from pathlib import Path
import sys
import unittest


sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
discovery = import_module("report-r81-discovery")


class FrozenDiscoveryTest(unittest.TestCase):
    def test_exact_titles_and_ids_keep_the_full_lexical_route(self):
        ids = {"rule.inventory.freeze", "rule.inventory.freeze@2"}
        titles = {"wms 批次冻结"}
        for question in ("ＷＭＳ 批次冻结", "如何应用「WMS 批次冻结」？", "核对 rule.inventory.freeze@2 的条件"):
            self.assertEqual(("EXACT_QUERY_LEXICAL", "normalizedCoverage"),
                             discovery.choose_route(question, True, ids, titles))
        self.assertEqual(("AUTHORIZED_VECTOR_RRF", "hybridRrf"),
                         discovery.choose_route("这个冻结怎么处理？", True, ids, titles))
        self.assertEqual(("NO_VECTOR_LEXICAL", "normalizedCoverage"),
                         discovery.choose_route("这个冻结怎么处理？", False, ids, titles))

    def test_replay_exposes_unindexed_evidence_loss_and_no_vector_fallback(self):
        title = "批次冻结"
        docs = {"81~rule.inventory.freeze~2": {"knowledgeId": "rule.inventory.freeze", "version": 2, "title": title}}
        ref = "rule.inventory.freeze@2"
        cases = [
            {"id": "exact", "release": 81, "question": title, "evidence": [ref]},
            {"id": "concept", "release": 81, "question": "这个冻结怎么处理？", "evidence": [ref]},
            {"id": "no-vector", "release": 81, "question": "库存什么时候冻结？", "evidence": [ref]},
        ]
        mode_ranks = {
            "bm25": (4, 5, 4), "normalizedCoverage": (1, 3, 2), "vector": (None, None, None),
            "bm25HybridRrf": (10, 10, 4), "hybridRrf": (8, 8, 2),
        }
        cohort = {"corpusSha256": "fixture", "coverageByCase": [
            {"id": case["id"], "expectedEvidence": 1, "expectedWithVectors": [], "expectedWithoutVectors": [ref],
             "queryVectorReceived": index < 2}
            for index, case in enumerate(cases)
        ], "variants": {mode: {"rows": [
            {"id": case["id"], "ranks": {ref: ranks[index]},
             "status": "QUERY_VECTOR_UNAVAILABLE" if mode == "vector" and index == 2 else "MEASURED"}
            for index, case in enumerate(cases)
        ]} for mode, ranks in mode_ranks.items()}}
        report = discovery.replay(cohort, cases, "fixture", docs, set())
        self.assertEqual([1, 8, 2], [row["ranks"][ref] for row in report["routingRows"]])
        self.assertEqual(3, report["unvectorizedEvidence"]["references"])
        self.assertEqual(0, report["unvectorizedEvidence"]["variants"]["vector"]["hitAt20"])
        self.assertEqual(2, report["variants"][discovery.ROUTED]["hitAt4"])
        cohort["coverageByCase"][0]["expectedWithoutVectors"] = []
        with self.assertRaisesRegex(ValueError, "覆盖"):
            discovery.replay(cohort, cases, "fixture", docs, set())

    def test_source_groups_are_review_tasks_and_never_generate_approvals(self):
        digest = "a" * 64
        card = {"classification": {"domain": "inventory", "topic": "safety"}, "type": "RULE"}
        docs = {"81~rule.inventory." + item + "~1": {"inputSha256": digest}
                for item in ("approved", "local", "pending")}
        prior = {"rule.inventory.approved@1"}
        cards = {
            ("rule.inventory.approved", 1): (card, "batch/approved.json", []),
            ("rule.inventory.local", 1): (card, "batch/local.json", [{"id": "source.local", "reuse": "PARAPHRASE_LINK_ONLY"}]),
            ("rule.inventory.pending", 1): (card, "batch/pending.json", []),
        }
        result = discovery.review_queue(cards, docs, prior, digest)
        self.assertEqual({"INSTALLED_PREVIOUS_GRANT": 1, "PENDING_SOURCE_AND_USE_REVIEW": 1,
                          "THIRD_PARTY_LOCAL_ONLY": 1}, result["counts"])
        self.assertTrue(all(not row["automaticApproval"] for row in result["cards"]))
        self.assertEqual({"inventory": {"safety": "rule.inventory.pending@1"}}, result["firstReviewByDomainAndTopic"])
        with self.assertRaisesRegex(ValueError, "第三方来源"):
            discovery.review_queue(cards, docs, {"rule.inventory.local@1"}, digest)


if __name__ == "__main__":
    unittest.main()
