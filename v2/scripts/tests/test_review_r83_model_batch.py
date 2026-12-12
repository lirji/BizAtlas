"""验证 R83 续批离线对账与待审清单的权限边界。"""

from decimal import Decimal
from hashlib import sha256
from importlib import import_module
import json
from pathlib import Path
import struct
import sys
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
review = import_module("review-r83-model-batch")


def write_private(path, contents):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(contents)
    path.chmod(0o600)


class R83ModelBatchReviewTests(unittest.TestCase):
    def test_embedding_ledger_sums_exact_nanodollars_and_rejects_incomplete_rows(self):
        ledger = struct.pack(">qqqq", 10, 15, 11, 31)
        self.assertEqual((2, Decimal("0.000000046")), review.binary_ledger(ledger))
        with self.assertRaises(ValueError):
            review.binary_ledger(ledger[:-1])

    def test_assistant_ledger_rejects_duplicate_dispatch(self):
        line = b"fixture\t2026-12-12\t0.001\n"
        with self.assertRaises(ValueError):
            review.assistant_ledger(line * 2)

    def test_reservation_without_usage_receipt_blocks_closed_batch(self):
        with TemporaryDirectory() as tmp:
            directory = Path(tmp)
            write_private(directory / "fixture.started", b"once")
            with self.assertRaises(ValueError):
                review.closed_receipts(directory)

    def test_aps_local_http_does_not_clear_unknown_provider_reservation(self):
        with TemporaryDirectory() as tmp:
            root = Path(tmp)
            private = root / "authorization/d-openai-r83-ledger"
            write_private(private / "tool-selection.tsv", b"fixture\t2026-12-12\t0.001918\n")
            write_private(private / "paid.started", b"100.9\n")
            grant = {"grants": [{"id": "fixture", "maxRequestsTotal": 1, "totalUsd": "0.001918"}]}
            write_private(private / "approval.private.json", json.dumps(grant).encode())
            response = {"http": 200, "answer": {"selectionFailure": "V2_MODEL_REMOTE_UNAVAILABLE"}}
            write_private(root / "runtime/aps-paid-3/aps-provider-receipt.private.json", json.dumps(response).encode())
            result = review.account_d(root)
        self.assertEqual((1, 0, 1), tuple(result[key] for key in ("reservations", "usageReceipts", "unknown")))
        self.assertEqual(Decimal("0.001918"), result["reservedUsd"])
        self.assertIsNone(result["upstreamHttpStatus"])
        self.assertIsNone(result["estimatedUsd"])
        self.assertEqual(0, result["automaticRetries"])

    def test_evidence_reader_rejects_public_file_and_symlink(self):
        with TemporaryDirectory() as tmp:
            path = Path(tmp) / "evidence"
            write_private(path, b"evidence")
            alias = path.with_name("alias")
            alias.symlink_to(path)
            with self.assertRaises(OSError):
                review.private_bytes(alias)
            path.chmod(0o644)
            with self.assertRaises(ValueError):
                review.private_bytes(path)

    def test_selection_keeps_source_restricted_and_historical_fragments_outside_candidate_list(self):
        def fragment(ref, ordinal, domain, kind, status="PENDING_FIELD_PERMISSION"):
            return {"locator": f"{ref}@1#{ordinal}", "inputSha256": "a" * 64, "textSha256": "b" * 64,
                    "fields": ["/title", "/summary"], "chunkPath": "/summary", "startOffset": 0, "endOffset": 5,
                    "inputTokenUpperBound": 90, "topic": domain, "domain": domain, "knowledgeType": kind,
                    "status": status, "text": "构拟原句", "contentMarkers": []}

        eligible = [fragment("rule.fixture", 0, "rule-domain", "RULE"),
                    fragment("rule.fixture", 1, "rule-domain", "RULE"),
                    fragment("flow.fixture", 0, "flow-domain", "FLOW")]
        restricted = [fragment("rule.restricted", 0, "rule-domain", "RULE"),
                      fragment("rule.previous", 0, "rule-domain", "RULE", "PILOT_REVIEW_CANDIDATE")]
        audit = {"authority": {"sequence": 83}, "fragments": restricted + eligible,
                 "references": {"rule.fixture@1": {"sourceRestrictions": []},
                                "flow.fixture@1": {"sourceRestrictions": []},
                                "rule.restricted@1": {"sourceRestrictions": ["fixture"]}}}
        data = json.dumps(audit).encode()

        with TemporaryDirectory() as tmp:
            path = Path(tmp) / "audit.json"
            write_private(path, data)
            with self.assertRaises(ValueError):
                review.review_manifest(path, 10)
            with patch.object(review, "AUDIT_SHA256", sha256(data).hexdigest()):
                manifest = review.review_manifest(path, 10)
        self.assertEqual({"process": 1, "rule": 1}, manifest["summary"]["forms"])
        self.assertEqual(0, manifest["summary"]["authorizedRequests"])
        self.assertEqual(2, len({row["locator"].split("#")[0] for row in manifest["candidates"]}))
        for row in manifest["candidates"]:
            self.assertNotIn("text", row)
            self.assertEqual("LOCAL_REVIEW_ONLY", row["status"])
            self.assertEqual("PENDING", row["fieldPermission"])


if __name__ == "__main__":
    unittest.main()
