import hashlib
import json
from pathlib import Path
import runpy
from tempfile import TemporaryDirectory
from types import SimpleNamespace
import unittest
from unittest.mock import patch
from uuid import uuid4


CODE = SimpleNamespace(**runpy.run_path(Path(__file__).resolve().parents[1] / "recover-formal-data.py"))
DATA = CODE.DATA


def write(path, payload):
    path.write_bytes(payload)
    return hashlib.sha256(payload).hexdigest()


def record(path, content):
    return write(path, json.dumps(content).encode())


class FormalRecoveryTest(unittest.TestCase):
    def test_seal_binds_cutoff_candidate_and_exact_media(self):
        with TemporaryDirectory() as directory:
            folder = Path(directory)
            database = folder / "input-database"
            database.mkdir()
            tables = {"example": {}}
            dumps = {
                schema: {"sha256": write(database / f"{schema}.sql.gz", schema.encode()), "tables": tables}
                for schema in DATA.LIVE
            }
            manifest_digest = record(database / "manifest.json", dumps)
            source_id = str(uuid4())
            database_receipt = folder / "db-receipt.json"
            record(database_receipt, {"action": "backup", "status": "pass", "project": DATA.FORMAL_PROJECT,
                                      "schemas": DATA.LIVE, "manifestSha256": manifest_digest,
                                      "checkpoint": {"serverUuid": source_id, "authorityPolicyEpoch": 42,
                                                     "writeFenceObserved": True, "governanceOutboxRows": 2,
                                                     "pendingOutboxRows": 1, "gtidDigest": "a" * 64,
                                                     "binaryLog": {"file": "binlog.000001", "position": 1024}}})
            media = folder / "input-media"
            objects = media / "objects"
            objects.mkdir(parents=True)
            image = b"constructed image bytes"
            image_digest = hashlib.sha256(image).hexdigest()
            write(objects / (image_digest + ".png"), image)
            media_digest = record(media / "manifest.json", {"assets": [
                {"sequence": 81, "knowledgeId": "example.first", "version": 1, "assetId": "figure-v1",
                 "sha256": image_digest},
                {"sequence": 82, "knowledgeId": "example.second", "version": 2, "assetId": "figure-v1",
                 "sha256": image_digest}]})
            candidate = folder / "candidate-source.json"
            candidate_digest = record(candidate, {
                "configurationAndSnapshotSha256": {"assets/media/manifest.json": media_digest}})
            cutoff = folder / "cutoff-source.sql.gz"
            cutoff_digest = write(cutoff, b"exact V1 cutoff")
            args = SimpleNamespace(database=database, database_receipt=database_receipt,
                                   media=media, candidate=candidate, candidate_sha256=candidate_digest,
                                   cutoff=cutoff, cutoff_sha256=cutoff_digest, governance=None,
                                   browser_publish=None, browser_withdraw=None, bundle=folder / "sealed")
            result = CODE.seal(args)
            self.assertEqual(8, result["databaseTables"])
            self.assertEqual((2, 1), (result["registeredMedia"]["references"], result["registeredMedia"]["objects"]))
            self.assertEqual(1, result["checkpoint"]["pendingOutboxRows"])
            args.bundle_sha256 = result["bundleSha256"]
            CODE.verify(args)
            write(args.bundle / "media" / "objects" / (image_digest + ".png"), b"changed image bytes")
            with self.assertRaisesRegex(ValueError, "摘要不符"):
                CODE.verify(args)

    def test_isolated_recovery_stops_before_docker_for_formal_write(self):
        with self.assertRaisesRegex(ValueError, "正式项目仅允许"):
            DATA.Mysql(DATA.FORMAL_PROJECT)

    def test_cutoff_receipt_must_bind_the_fenced_v1_database(self):
        with TemporaryDirectory() as directory:
            folder = Path(directory)
            capture = record(folder / "capture.json", {})
            database = folder / "final.sql.gz"
            digest = write(database, b"final database")
            snapshot = folder / "snapshot.json"
            uuid = str(uuid4())
            receipt = {"captureSha256": capture,
                       "source": {"uuid": uuid, "readOnly": "1", "superReadOnly": "1", "persisted": ["ON"]},
                       "dailyDatabase": {"file": database.name, "sha256": digest, "bytes": database.stat().st_size}}
            args = SimpleNamespace(source_receipt=snapshot, source_receipt_sha256=record(snapshot, receipt),
                                   dump=database, sha256=digest)
            self.assertEqual(uuid, DATA.verified_v1_source(args))
            receipt["source"]["persisted"] = []
            args.source_receipt_sha256 = record(snapshot, receipt)
            with self.assertRaisesRegex(ValueError, "持久化停写"):
                DATA.verified_v1_source(args)

    def test_mapped_queries_preserve_review_history_and_suppress_native_answer(self):
        draft = CODE.draft_source("knowledge_draft", ("id", "base_version_id", "base_release"), ("id",))
        self.assertIn("c.version_id=v.id", draft)
        self.assertIn("COALESCE(p.base_version_id,c.version_id)", draft)
        self.assertIn("UNION ALL", draft)
        audit = CODE.audit_source(("id", "action_code"))
        self.assertIn("ROW_NUMBER() OVER(ORDER BY p.id)", audit)
        self.assertIn(DATA.CUTOFF, audit)
        assistant = CODE.assistant_source(("question", "answer"))
        self.assertIn("WHEN 'V1' THEN s.answer", assistant)
        self.assertIn("'snapshot',-1", assistant)
        self.assertNotIn("s.answer->'$.evidence'", assistant)

    def test_frozen_review_image_content_can_match_despite_later_archive_timestamp(self):
        class Columns:
            def columns(self, schema, table):
                return {"id": DATA.PRIMARY_KEY_MARKER, "image_bytes": "", "created_at": ""}

        checks = dict(CODE.exact_backup_checks(Columns()))
        self.assertIn("a.`image_bytes` <=> BINARY p.`image_bytes`", checks["审核历史图像"])
        self.assertNotIn("created_at", checks["审核历史图像"])
        projection = CODE.draft_source("draft_illustration", ("id", "image_bytes", "created_at"), ("id",))
        self.assertIn("p.`created_at`", projection)

    def test_browser_recovery_seals_both_exact_outbox_events_at_the_database_fence(self):
        with TemporaryDirectory() as directory:
            folder = Path(directory)
            stored = folder / "stored"
            stored.mkdir()
            project = "bizatlas-v2-cutover-demo"
            digest = "c" * 64
            publish = folder / "published.json"
            withdraw = folder / "withdrawn.json"
            common = {"project": project, "phase": "passed", "reviewId": 23, "sequence": 1000000000,
                      "candidateSha256": digest}
            first, last = str(uuid4()), str(uuid4())
            record(publish, common | {"action": "publish", "draftId": str(uuid4()), "eventId": first})
            record(withdraw, common | {"action": "withdraw", "eventId": last})
            args = SimpleNamespace(browser_publish=publish, browser_withdraw=withdraw, candidate_sha256=digest)
            checkpoint = {"binaryLog": {"position": 5000}}

            class Source:
                def backup_checkpoint(self):
                    return checkpoint

                def sql(self, statement):
                    if "governance_outbox" in statement:
                        self.assert_outbox = "published_at IS NOT NULL" in statement
                        if first in statement:
                            return ["3\t" + "d" * 64]
                        if last in statement:
                            return ["4\t" + "e" * 64]
                    self.assert_withdrawn = "v.state='WITHDRAWN'" in statement
                    return ["f" * 64]

            source = Source()
            with patch.object(DATA, "Mysql", return_value=source) as constructor:
                proof = CODE.seal_browser(args, stored, {"project": project, "checkpoint": checkpoint})
            constructor.assert_called_once_with(project, backup_only=True)
            self.assertTrue(source.assert_outbox)
            self.assertTrue(source.assert_withdrawn)
            content = {"browserRecovery": proof, "candidateSha256": digest}
            self.assertEqual({"publish": first, "withdraw": last},
                             CODE.verified_browser(stored, content, {"project": project})["events"])
            self.assertEqual({"publish": "d" * 64, "withdraw": "e" * 64}, proof["committed"]["outboxSha256"])
            with self.assertRaisesRegex(ValueError, "当前候选"):
                CODE.browser_sample(publish, withdraw, project, "0" * 64)
            record(stored / "browser-withdraw.json", common | {"action": "withdraw", "eventId": str(uuid4())})
            with self.assertRaisesRegex(ValueError, "摘要不符"):
                CODE.verified_browser(stored, content, {"project": project})

    def test_browser_proof_rejects_unconfirmed_native_outbox(self):
        class Source:
            def sql(self, statement):
                if "governance_outbox" in statement:
                    return []
                return ["f" * 64]

        sample = {"draftId": str(uuid4()), "reviewId": 23, "sequence": 1000000000,
                  "events": {"publish": str(uuid4()), "withdraw": str(uuid4())}}
        with self.assertRaisesRegex(ValueError, "缺少已确认的权威 Outbox"):
            CODE.browser_commit_proof(Source(), sample)

    def test_governance_receipt_requires_same_source_and_epoch(self):
        with TemporaryDirectory() as directory:
            path = Path(directory) / "governance.json"
            server = str(uuid4())
            checkpoint = {"serverUuid": server, "authorityPolicyEpoch": 12, "governanceOutboxRows": 1}
            governance = {"state": "passed", "project": "source", "serverId": server, "policyEpoch": 12,
                          "writeFenceObserved": True, "events": [{"eventId": str(uuid4())}]}
            record(path, governance)
            self.assertEqual(1, CODE.validate_governance(path, checkpoint, "source")["events"])
            governance["policyEpoch"] += 1
            record(path, governance)
            with self.assertRaisesRegex(ValueError, "水位"):
                CODE.validate_governance(path, checkpoint, "source")


if __name__ == "__main__":
    unittest.main()
