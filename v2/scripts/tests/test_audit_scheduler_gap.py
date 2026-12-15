"""构拟中断边界和不同状态，不访问运行实例。"""

from pathlib import Path
import runpy
import unittest
from unittest.mock import patch


AUDIT = runpy.run_path(str(Path(__file__).resolve().parents[2] / "runtime/audit_scheduler_gap.py"))


class GapAuditTest(unittest.TestCase):
    def setUp(self):
        self.rows = [
            ["15884", "2", "2026-12-13 20:31:34", "200", "200", ""],
            ["15885", "1", "2026-12-13 20:31:49", "200", "200", "daily-r81"],
            ["15886", "1", "2026-12-15 00:53:42", "200", "200", "daily-r81"],
            ["15887", "2", "2026-12-15 00:53:58", "200", "200", ""],
            ["0"], ["0", "2", "2"],
            ["42dd0dfe-7e49-3339-ac63-4ef32bd61a9b", "1", "1", "81", "175", "175", "175", "before"],
            ["bcf08610-d1f1-33c7-9547-99925914099f", "1", "1", "81", "175", "175", "175", "after"],
        ]

    def incident(self):
        inspect = AUDIT["incident"]
        with patch.dict(inspect.__globals__, query=lambda sql: self.rows):
            return inspect()

    def test_completed_edges_do_not_cover_missing_slots(self):
        report = self.incident()
        self.assertEqual((2, 112, 0), (report["registeredTotal"], report["unregistered"], report["pending"]))
        self.assertEqual("2026-12-13T20:45:00+00:00", report["windows"][0]["utc"])
        self.assertEqual("2026-12-15T00:30:00+00:00", report["windows"][-1]["utc"])

    def test_pending_is_registered_and_different_is_separate(self):
        self.rows[5] = ["0", "3", "4"]
        self.rows.append(["8b3fda07-58e1-3f14-836c-e1d97b7f2447", "1", "0", "81", "175", "NULL", "NULL", "NULL"])
        self.rows.append(["61370ba6-d0ef-3561-9f9e-8c73895b14f8", "1", "1", "81", "175", "175", "174", "end"])
        report = self.incident()
        self.assertEqual((110, 1, 1), (report["unregistered"], report["pending"], report["different"]))

    def test_missing_boundary_and_duplicate_projection_fail(self):
        self.rows[2][5] = ""
        with self.assertRaises(ValueError):
            self.incident()
        proof = AUDIT["compare"]("index", [{"v": 1}, {"v": 2}], [{"v": 1}, {"v": 1}])["index"]
        self.assertEqual((1, 1), (proof["missing"], proof["extra"]))


if __name__ == "__main__":
    unittest.main()
