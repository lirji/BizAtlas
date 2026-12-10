import importlib.util
from pathlib import Path
import struct
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import Mock, patch


spec = importlib.util.spec_from_file_location("v1_cutover_source", Path(__file__).parents[1] / "v1-cutover-source.py")
source = importlib.util.module_from_spec(spec)
spec.loader.exec_module(source)


class V1CutoverSourceTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        root = Path(tmp.name)
        self.bundle = root / "v2-cutover-test"
        self.bundle.mkdir(mode=0o700)
        self.args = SimpleNamespace(bundle=self.bundle)
        self.fence = root / "v1-write-fence"
        override = patch.object(source, "FENCE", self.fence)
        override.start()
        self.addCleanup(override.stop)
        self.capture = self.bundle / "capture.json"
        source.save(self.capture, {"sourceAtCapture": {"readOnly": "0"}})
        self.entry = {"bundle": str(self.bundle), "captureSha256": source.digest(self.capture),
                      "phase": "fenced"}

    def test_macos_process_keeps_quoted_arguments_and_environment_without_exporting_unrelated_keys(self):
        argv = b"java\0-jar\0/path with space/bizatlas.jar\0"
        payload = b"BIZATLAS_LOCAL_PASSWORD=value with space\0PATH=/usr/bin\0GH_TOKEN=must-not-copy\0"
        parsed = source.parse_procargs(struct.pack("i", 3) + b"/usr/bin/java\0\0\0" + argv + payload)
        self.assertEqual(["java", "-jar", "/path with space/bizatlas.jar"], parsed["argv"])
        self.assertEqual({"BIZATLAS_LOCAL_PASSWORD": "value with space", "PATH": "/usr/bin"}, parsed["env"])

    def test_snapshot_cannot_reuse_another_capture(self):
        source.save(self.fence, self.entry | {"bundle": "/other"})
        with self.assertRaisesRegex(ValueError, "窗口状态"):
            source.checkpoint(self.args, "fenced")

    def test_v1_writable_recovery_refuses_after_handoff(self):
        source.save(self.fence, self.entry | {"phase": "handed-off"})
        mysql = Mock()
        with self.assertRaisesRegex(ValueError, "窗口状态"):
            source.resume(self.args, mysql, {})
        mysql.sql.assert_not_called()

    def test_damaged_snapshot_cannot_advance_handoff(self):
        manifest = self.bundle / "snapshot.json"
        source.save(manifest, {"anything": 0})
        source.save(self.fence, self.entry | {"snapshot": manifest.name, "snapshotSha256": source.digest(manifest)})
        source.save(manifest, {"anything": 1})
        with patch.object(source, "assert_fenced"), patch.object(source, "listeners", return_value=set()):
            with self.assertRaisesRegex(ValueError, "回执变化"):
                source.handoff(self.args, Mock())
        self.assertEqual("fenced", source.load(self.fence)["phase"])

    def test_handoff_requires_the_healthy_read_only_v2_entry(self):
        snapshot = self.bundle / "snapshot.json"
        dump = self.bundle / "source.sql.gz"
        dump.write_bytes(b"frozen")
        artifact = {"file": dump.name, "sha256": source.digest(dump)}
        state = {"superReadOnly": "1", "uuid": "v1-uuid"}
        source.save(snapshot, {"source": state, "captureSha256": self.entry["captureSha256"],
                               "allDatabases": artifact, "dailyDatabase": artifact})
        source.save(self.fence, self.entry | {"snapshot": snapshot.name, "snapshotSha256": source.digest(snapshot)})
        web = self.bundle / "web-published.json"
        precheck = self.bundle / "write-precheck.json"
        self.args.web_receipt = web
        self.args.precheck_receipt = precheck
        approval = {"schemaVersion": source.WRITE_PRECHECK_VERSION, "passed": True, "project": "bizatlas-v2-formal",
                    "sourceDatabaseUuid": state["uuid"], "migrationReceiptSha256": "a" * 64,
                    "origin": "http://127.0.0.1:15173", "writeConfigured": False,
                    "sourceCaptureSha256": self.entry["captureSha256"], "sourceSnapshotSha256": source.digest(snapshot)}
        with patch.object(source, "assert_fenced", return_value=state), \
                patch.object(source, "listeners", return_value={10}), patch.object(source, "command") as curl:
            receipt = {"project": "bizatlas-v2-formal", "origin": "http://127.0.0.1:15173", "writeConfigured": True}
            source.save(web, receipt)
            with self.assertRaisesRegex(ValueError, "只读模式"):
                source.handoff(self.args, Mock())
            curl.assert_not_called()
            source.save(web, receipt | {"writeConfigured": False})
            source.save(precheck, approval | {"webReceiptSha256": source.digest(web), "sourceSnapshotSha256": "0" * 64})
            with self.assertRaisesRegex(ValueError, "预检"):
                source.handoff(self.args, Mock())
            self.assertEqual("fenced", source.load(self.fence)["phase"])
            curl.assert_not_called()
            source.save(precheck, approval | {"webReceiptSha256": source.digest(web)})
            with patch("builtins.print"):
                source.handoff(self.args, Mock())
                source.handoff(self.args, Mock())
            self.assertEqual(2, curl.call_count)
        state = source.load(self.fence)
        self.assertEqual("handoff-ready", state["phase"])
        self.assertEqual(source.digest(web), state["webReceiptSha256"])
        self.assertEqual(source.digest(precheck), state["precheckSha256"])

    def test_stop_processes_before_making_database_read_only(self):
        mysql = Mock()
        calls = []
        mysql.sql.side_effect = lambda statement: calls.append(statement)
        state = {"readOnly": "0", "uuid": "v1-uuid"}
        record = {"sourceAtCapture": state, "dockerContext": "local", "launch": {"frontend": {}, "backend": {"pid": 29}}}
        with patch("builtins.print"), patch.object(source, "terminate", side_effect=lambda role, _: calls.append(role)), \
                patch.object(source, "assert_fenced", side_effect=lambda _: calls.append("verified")):
            source.fence(self.args, mysql, record, state)
        self.assertEqual(["frontend", "backend", "SET PERSIST super_read_only=ON;", "verified"], calls)
        sealed = source.load(self.fence)
        self.assertEqual("fenced", sealed["phase"])
        self.assertEqual(("local", "v1-uuid", 29), (
            sealed["sourceDockerContext"], sealed["sourceDatabaseUuid"], sealed["sourceBackendPid"]))

    def test_verified_source_rejects_replacement_database_or_old_backend_process(self):
        state = {"uuid": "v1-uuid", "readOnly": "1", "superReadOnly": "1", "persisted": ["ON"]}
        snapshot = self.bundle / "verified-snapshot.json"
        source.save(snapshot, {"source": state, "captureSha256": self.entry["captureSha256"]})
        entry = self.entry | {"snapshot": snapshot.name, "snapshotSha256": source.digest(snapshot),
                              "sourceDatabaseUuid": state["uuid"], "sourceDockerContext": "local", "sourceBackendPid": 28}
        with patch.object(source, "SourceMysql") as mysql, patch.object(source, "assert_fenced") as validate, \
                patch.object(source.subprocess, "run") as process:
            validate.return_value = state | {"uuid": "other-instance"}
            with self.assertRaisesRegex(ValueError, "数据库"):
                source.verify_live_fence(entry)
            mysql.assert_called_once_with("local")
            process.assert_not_called()
            validate.return_value = state
            process.return_value = SimpleNamespace(returncode=0, stderr="", stdout=str(source.RUNTIME / "bizatlas.jar"))
            with self.assertRaisesRegex(ValueError, "原后端仍在运行"):
                source.verify_live_fence(entry)
            process.return_value = SimpleNamespace(returncode=1, stderr="", stdout="")
            self.assertEqual(state, source.verify_live_fence(entry))


if __name__ == "__main__":
    unittest.main()
