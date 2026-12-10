"""Checks for the formal deactivation boundary without touching a running project."""

import json
from pathlib import Path
import runpy
import sys
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import Mock, patch

RUNTIME = Path(__file__).resolve().parents[2] / "runtime"
sys.path.insert(0, str(RUNTIME))
try:
    SCRIPT = runpy.run_path(str(RUNTIME / "disable-formal-identity.py"))
finally:
    sys.path.remove(str(RUNTIME))

ISSUER = "http://127.0.0.1:28919/realms/bizatlas-v2-daily"
SUBJECT = "11111111-1111-1111-1111-111111111111"
MANAGER = "22222222-2222-2222-2222-222222222222"


def user(subject=SUBJECT, login="reader", enabled=True):
    return {"id": subject, "username": login, "enabled": enabled}


class BusinessBindingTest(unittest.TestCase):
    def test_exact_binding_and_manager_policy_are_checked_transactionally(self):
        sql = SCRIPT["disable_bindings_sql"](ISSUER, SUBJECT, 8, "reader'probe", [MANAGER])
        self.assertIn("START TRANSACTION;", sql)
        self.assertIn("COMMIT;", sql)
        self.assertEqual(sql.count("FOR UPDATE"), 3)
        self.assertEqual(sql.count("SET state='DISABLED'"), 3)
        self.assertEqual(sql.count("AND state='ACTIVE';"), 3)
        self.assertEqual(sql.count("SET epoch=epoch+1"), 3)
        self.assertIn("AND own.role_code='ADMIN'", sql)
        self.assertIn("AND g.workspace_id=w.id AND b.subject IN", sql)
        self.assertIn("issuer=" + SCRIPT["binary"](ISSUER), sql)
        self.assertNotIn("reader'probe", sql)
        self.assertNotIn("INSERT INTO bizatlas_v2_governance_sandbox_acceptance.workspace_grant", sql)

    def test_last_operational_manager_and_client_account_are_rejected(self):
        admin = Mock()
        admin.user.return_value = user(login="service-account-bizatlas-v2-search-projection")
        window = Mock()
        with self.assertRaises(ValueError):
            SCRIPT["disable"](window, admin, 8, "service-account-bizatlas-v2-search-projection", SUBJECT)
        window.mysql.assert_not_called()

        admin.user.return_value = user()
        window.issuer.return_value = ISSUER
        window.mysql.return_value = f"{MANAGER.encode().hex()}\t{'owner'.encode().hex()}\n"
        admin.is_current_manager.return_value = False
        with self.assertRaises(ValueError):
            SCRIPT["disable"](window, admin, 8, "reader", SUBJECT)
        self.assertEqual(window.mysql.call_count, 1)
        self.assertTrue(window.mysql.call_args.args[0].startswith("SELECT DISTINCT"))
        admin.disable_login.assert_not_called()

    def test_idp_failure_leaves_all_domains_disabled_and_retry_completes(self):
        admin = Mock()
        admin.user.return_value = user()
        admin.is_current_manager.return_value = True
        admin.logout.side_effect = [OSError("realm timeout"), None]
        with tempfile.TemporaryDirectory() as temporary:
            window = Mock()
            window.private = Path(temporary)
            window.issuer.return_value = ISSUER
            window.args = SimpleNamespace(project="bizatlas-v2-cutover-proof")
            alternate = f"{MANAGER.encode().hex()}\t{'owner'.encode().hex()}\n"
            window.mysql.side_effect = [alternate, "1\t1\t1", alternate, "0\t0\t0"]
            window.save_json.side_effect = lambda path, payload: path.write_text(json.dumps(payload))
            with patch("builtins.print"):
                with self.assertRaisesRegex(RuntimeError, "业务域已确认停用"):
                    SCRIPT["disable"](window, admin, 8, "reader", SUBJECT)
                path, = window.private.glob("identity-disabled-*.json")
                before = json.loads(path.read_text())
                self.assertTrue(before["businessBindingsDisabled"])
                self.assertTrue(before["keycloakLoginDisabled"])
                self.assertFalse(before["keycloakSessionsCleared"])
                admin.user.return_value = user(enabled=False)
                SCRIPT["disable"](window, admin, 8, "reader", SUBJECT)
                after = json.loads(path.read_text())
            self.assertTrue(after["businessBindingsDisabled"])
            self.assertTrue(after["keycloakSessionsCleared"])
            self.assertEqual(after["policyEpochsAdvanced"], 0)


class RealmTest(unittest.TestCase):
    def test_disable_login_submits_only_the_exact_subject_flag_then_clears_sessions(self):
        admin = SCRIPT["RealmAdmin"](28919, "fixture-bearer-not-used")
        with patch.object(admin, "request", side_effect=[user(), None, user(enabled=False), None, []]) as http:
            admin.disable_login(SUBJECT, "reader")
            admin.logout(SUBJECT)
        self.assertEqual(http.call_args_list[1].args, (f"/users/{SUBJECT}", "PUT", {"enabled": False}))
        self.assertEqual(http.call_args_list[3].args, (f"/users/{SUBJECT}/logout", "POST"))
        self.assertEqual(http.call_args_list[4].args, (f"/users/{SUBJECT}/sessions",))


if __name__ == "__main__":
    unittest.main()
