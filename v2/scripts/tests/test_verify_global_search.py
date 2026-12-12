"""测试独立搜索计分需要同角色打开精确证据。"""

from importlib import import_module
import io
import json
from pathlib import Path
import sys
import unittest
from urllib.error import HTTPError


sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
search = import_module("verify-global-search")

SEQUENCE = 81
EXPECTED = "card.review@3"
CASE = {"id": "fixture", "category": "构拟", "release": SEQUENCE, "question": "分批结算",
        "evidence": [EXPECTED]}
DETAIL = {"reference": {"sequence": SEQUENCE, "knowledgeId": "card.review", "version": 3},
          "purpose": "EXPLORATION"}


class IndependentSearchScoringTest(unittest.TestCase):
    def test_reference_requires_the_unsigned_version_used_by_the_authority(self):
        self.assertTrue(search.precise_reference("card.review@4294967295"))
        for invalid in ("card.review@4294967296", "card.review@01", {"version": 1}):
            with self.subTest(value=invalid):
                self.assertFalse(search.precise_reference(invalid))

    def run_scoring(self, detail=DETAIL, status=200, verify_evidence=True):
        self.reads = []

        def fetch(path, media_type, limit):
            self.reads.append(path)
            if path.startswith("/api/v2/search/"):
                page = {"sequence": SEQUENCE, "policyEpoch": 8, "total": 1, "items": [
                    {"ref": {"workspace": "reference", "id": "card.review", "version": 3}},
                ]}
                return json.dumps(page).encode()
            self.assertEqual(path, "/api/v2/knowledge/reference/releases/81/read/card.review/3?purpose=EXPLORATION")
            if status != 200:
                raise HTTPError(path, status, "", None, io.BytesIO())
            return json.dumps(detail).encode()

        return search.score_cases(fetch, [CASE], "fixture", diagnostic_depth=21, verify_evidence=verify_evidence)

    def test_counts_only_exact_readable_evidence_and_preserves_original_rank(self):
        readable = self.run_scoring()
        self.assertEqual(readable["hitAt4"], 1)
        self.assertEqual(readable["hitAtDiagnosticDepth"], 1)
        for status in (403, 404):
            with self.subTest(status=status):
                denied = self.run_scoring(status=status)
                row = denied["queries"][0]
                self.assertEqual(denied["hitAt4"], 0)
                self.assertEqual(denied["hitAtDiagnosticDepth"], 0)
                self.assertEqual(row["searchCandidateRanks"], {EXPECTED: 1})
                self.assertEqual(row["evidenceReadHttp"], {EXPECTED: status})
                self.assertEqual(row["ranks"], {EXPECTED: None})

    def test_blocks_authority_failure_or_wrong_exact_version(self):
        with self.assertRaisesRegex(ValueError, "HTTP 503"):
            self.run_scoring(status=503)
        wrong = {**DETAIL, "reference": {**DETAIL["reference"], "version": 2}}
        with self.assertRaisesRegex(ValueError, "精确版本"):
            self.run_scoring(detail=wrong)

    def test_public_regression_still_scores_search_results_without_detail_reads(self):
        public = self.run_scoring(status=403, verify_evidence=False)
        self.assertEqual(len(self.reads), 1)
        self.assertEqual(public["hitAt4"], 1)
        self.assertEqual(public["macroRecallAt4"], 1)
        self.assertEqual(public["policyEpochByRelease"], {SEQUENCE: 8})
        self.assertNotIn("evidenceReadHttp", public["queries"][0])

    def test_macro_recall_keeps_missing_evidence_in_the_original_denominator(self):
        rows = [{"ranks": {EXPECTED: 3, "card.check@1": None}}, {"ranks": {}}, {"ranks": {EXPECTED: 19}}]
        self.assertEqual(search.macro_recall(rows, 4), 0.25)
        self.assertEqual(search.macro_recall(rows, 20), 0.75)

    def test_refuses_to_mix_two_policy_epochs_for_one_release(self):
        epochs = iter((8, 9))

        def fetch(path, media_type, limit):
            return json.dumps({"sequence": SEQUENCE, "policyEpoch": next(epochs), "total": 0, "items": []}).encode()

        with self.assertRaisesRegex(ValueError, "评测策略发生变化"):
            search.score_cases(fetch, [CASE, {**CASE, "id": "second"}], "fixture")
