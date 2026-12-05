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

    def test_stop_processes_before_making_database_read_only(self):
        mysql = Mock()
        calls = []
        mysql.sql.side_effect = lambda statement: calls.append(statement)
        state = {"readOnly": "0"}
        record = {"sourceAtCapture": state, "launch": {"frontend": {}, "backend": {}}}
        with patch.object(source, "terminate", side_effect=lambda role, _: calls.append(role)), \
                patch.object(source, "assert_fenced", side_effect=lambda _: calls.append("verified")):
            source.fence(self.args, mysql, record, state)
        self.assertEqual(["frontend", "backend", "SET PERSIST super_read_only=ON;", "verified"], calls)
        self.assertEqual("fenced", source.load(self.fence)["phase"])


if __name__ == "__main__":
    unittest.main()
