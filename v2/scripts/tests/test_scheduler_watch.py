"""对账告警需要正向回执方可恢复。"""
import json
import runpy
import tempfile
import unittest
from pathlib import Path

watch = runpy.run_path(str(Path(__file__).resolve().parents[2] / "runtime/scheduler_watch.py"))


class WatchTest(unittest.TestCase):
    def setUp(self):
        self.state = {}
        self.row = dict(time=5000, enabled=2, successful=2, failed=0, differences=0, age=60,
                        http=True, current=40, max=100, startTicks=1)

    def events(self, **changes):
        self.row["time"] += 60
        return {item["code"]: item["status"] for item in watch["changes"](self.row | changes, self.state)}

    def test_memory_and_http_are_independent_and_deduplicated(self):
        self.assertEqual(self.events(current=80), {"MEMORY_80": "ALERT"})
        self.assertEqual(self.events(current=80), {})
        self.assertEqual(self.events(http=False, current=93), {"ADMIN_DOWN": "ALERT", "MEMORY_90": "ALERT"})
        self.assertEqual(self.events(), {"ADMIN_DOWN": "RECOVERED", "MEMORY_90": "RECOVERED",
                                         "MEMORY_80": "RECOVERED"})

    def test_old_success_cannot_mask_missing_new_publication(self):
        self.assertEqual(self.events(native=True, batchAge=1201, age=20), {"RECEIPT_STALE": "ALERT"})
        self.assertEqual(self.events(native=True, batchAge=5), {"RECEIPT_STALE": "RECOVERED"})
        self.assertEqual(self.events(headInvalid=True), {"DIVERGENCE": "ALERT"})
        self.assertEqual(self.events(age=100), {})
        self.assertEqual(self.events(age=5), {"DIVERGENCE": "RECOVERED"})

    def test_disconnect_cannot_clear_previous_incident(self):
        self.assertEqual(self.events(successful=1, failed=1, differences=1),
                         {"STALLED": "ALERT", "TASK_FAILURE": "ALERT", "DIVERGENCE": "ALERT"})
        events = list(watch["changes"](dict(time=5120, http=True, current=40, max=100), self.state))
        self.assertEqual([item["code"] for item in events], ["DB_DOWN"])
        self.assertEqual(self.events(time=5180, age=1), {"STALLED": "RECOVERED", "TASK_FAILURE": "RECOVERED",
                                                        "DIVERGENCE": "RECOVERED", "DB_DOWN": "RECOVERED"})

    def test_restart_and_gap(self):
        self.events()
        self.assertEqual(self.events(time=5500, startTicks=2), {"SAMPLE_GAP": "ALERT", "RESTART": "EVENT"})
        self.assertNotIn("RESTART", self.events(time=5560, startTicks=2, http=False, successful=0))
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder)
            (path / "samples.jsonl").write_text(json.dumps(self.row) + "\n" +
                                                json.dumps(dict(time=5500, error="down")) + "\n")
            result = watch["report"](path)
            self.assertEqual(result["missing"], 2)
            self.assertEqual(result["maxGap"], 320)
