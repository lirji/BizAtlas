"""Keep lexical metrics and uncovered vector evidence independently reportable."""

from importlib import import_module
import json
from pathlib import Path
import sys
import unittest


sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
ablation = import_module("evaluate-r81-lexical-ablation")


class VectorEligibilityTest(unittest.TestCase):
    def setUp(self):
        self.receipt = {"sequence": 81, "policyEpoch": 81, "contentSha256": "a" * 64}
        self.inventory = {**self.receipt, "inputSourceSha256": self.receipt["contentSha256"],
                          "counts": {"cards": 2, "candidateChunks": 1, "pendingCards": 1,
                                     "approvedCards": 0, "succeededCards": 0,
                                     "approvedChunks": 0, "succeededChunks": 0},
                          "chunks": [{"locator": "fixture.first@1#0", "status": "pending", "textSha256": "b" * 64}]}
        self.valid = {"fixture.first@1", "fixture.second@2"}
        self.cases = [{"id": "f01", "evidence": ["fixture.first@1", "fixture.second@2"]},
                      {"id": "f02", "evidence": []}]

    def report(self):
        return ablation.vector_eligibility(json.dumps(self.inventory).encode(), self.receipt, self.valid, self.cases)

    def test_pending_is_distinct_from_measured_failure(self):
        result = self.report()
        self.assertEqual(2, result["fullReleaseCards"])
        self.assertEqual(0, result["installedVectorCards"])
        self.assertEqual("PENDING_DOCUMENT_AND_QUERY_AUTHORIZATION", result["unmeasuredRoutes"]["vector"])
        self.assertEqual(["fixture.first@1"], result["rows"][0]["expectedEvidencePending"])
        self.assertEqual(["fixture.second@2"], result["rows"][0]["expectedEvidenceOutsideCandidates"])
        self.assertEqual("NOT_MEASURED", result["rows"][1]["vectorRouteStatus"])

    def test_inventory_must_belong_to_same_exact_snapshot(self):
        self.inventory["policyEpoch"] += 1
        with self.assertRaisesRegex(ValueError, "快照"):
            self.report()

    def test_approval_cannot_be_inferred_from_inventory(self):
        self.inventory["counts"]["approvedCards"] = 1
        with self.assertRaisesRegex(ValueError, "待审阅清单"):
            self.report()


if __name__ == "__main__":
    unittest.main()
