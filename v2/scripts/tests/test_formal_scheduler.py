from pathlib import Path
import runpy
import unittest
from unittest.mock import Mock


SCHEDULER = runpy.run_path(str(Path(__file__).resolve().parents[2] / "runtime/formal_scheduler.py"))


class FormalSchedulerTest(unittest.TestCase):
    def test_enables_two_fixed_jobs_and_reports_next_time(self):
        mysql = Mock(return_value=(
            "schedule_lock\nreferenceReconciliationConsume\tFIRST\tFIX_RATE\t45\t1\t30000\t\n"
            "referenceReconciliationDispatch\tSHARDING_BROADCAST\tFIX_RATE\t30\t1\t45000\tdaily-current\n"
        ))
        receipt = SCHEDULER["set_daily_schedule"](mysql, True)
        self.assertEqual([30000, 45000], [job["nextTriggerMillis"] for job in receipt])
        sql = mysql.call_args.args[0]
        self.assertIn("WHERE lock_name='schedule_lock' FOR UPDATE", sql)
        self.assertIn("COUNT(DISTINCT j.executor_handler)=2", sql)
        self.assertNotIn("access_token", sql)

    def test_disables_jobs_without_deleting_job_or_history(self):
        mysql = Mock(return_value=(
            "schedule_lock\nreferenceReconciliationConsume\tFIRST\tNONE\t\t0\t0\t\n"
            "referenceReconciliationDispatch\tSHARDING_BROADCAST\tNONE\t\t0\t0\t\n"
        ))
        receipt = SCHEDULER["set_daily_schedule"](mysql, False)
        self.assertTrue(all(not job["enabled"] for job in receipt))
        self.assertNotIn("DELETE", mysql.call_args.args[0])
        mysql.return_value = "schedule_lock\n"
        with self.assertRaises(ValueError):
            SCHEDULER["set_daily_schedule"](mysql, False)


if __name__ == "__main__":
    unittest.main()
