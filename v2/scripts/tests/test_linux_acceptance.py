"""Regression tests for the isolated scheduler bootstrap."""

from pathlib import Path
import runpy
import tempfile
import unittest
from unittest.mock import patch


RUNTIME = runpy.run_path(Path(__file__).resolve().parents[2] / "runtime" / "linux-acceptance.py")
WINDOW = RUNTIME["Window"]
OBSERVED_JOBS = ("referenceReconciliationConsume\t2\tNONE\t0\tFIRST\n"
                 "referenceReconciliationDispatch\t1\tNONE\t0\tSHARDING_BROADCAST\n")


class SchedulerBootstrapTest(unittest.TestCase):
    def test_fresh_schema_omits_vendor_samples_and_registers_only_paused_jobs(self):
        window = WINDOW.__new__(WINDOW)
        window.values = {"ACCEPTANCE_XXL_ADMIN_PASSWORD": "example-password-for-test-only",
                         "ACCEPTANCE_XXL_ACCESS_TOKEN": "example-executor-token-for-test-only"}
        with tempfile.TemporaryDirectory() as directory:
            window.assets = Path(directory)
            (window.assets / "xxl-job.sql").write_text(
                "CREATE DATABASE xxl_job;\nUSE xxl_job;\n-- verified schema fixture\n"
                + RUNTIME["XXL_DEFAULT_DATA"] + "\nINSERT INTO fixture VALUES (1);\n")
            with patch.dict(WINDOW.prepare_xxl.__globals__, {"digest": lambda _path: RUNTIME["XXL_SHA256"]}), \
                 patch.object(window, "mysql", side_effect=["", "", "", OBSERVED_JOBS]) as mysql:
                jobs = window.prepare_xxl()
        self.assertEqual(mysql.call_args_list[1].args[0], "-- verified schema fixture")
        setup = mysql.call_args_list[2].args[0]
        self.assertEqual(setup.count("INSERT INTO xxl_job_info"), 2)
        self.assertIn("'NONE','','DO_NOTHING','SHARDING_BROADCAST'", setup)
        self.assertIn("WHERE NOT EXISTS", setup)
        self.assertTrue(setup.endswith("COMMIT;"))
        self.assertEqual([row["route"] for row in jobs], ["FIRST", "SHARDING_BROADCAST"])
        self.assertTrue(all(row["schedule"] == "NONE" and not row["active"] for row in jobs))
