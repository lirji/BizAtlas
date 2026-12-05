"""Checks for formal enrollment, controlled startup and credential handover."""

import json
from pathlib import Path
import runpy
import stat
import sys
import tempfile
import unittest
from unittest.mock import Mock, patch
from urllib.error import URLError

RUNTIME_DIR = Path(__file__).resolve().parents[2] / "runtime"
sys.path.insert(0, str(RUNTIME_DIR))
try:
    RUNTIME = runpy.run_path(str(RUNTIME_DIR / "formal-runtime.py"))
    from formal_identity import BROWSER_ROLES, REALM, WORKERS, approved_accounts, binding_sql, realm_document
finally:
    sys.path.remove(str(RUNTIME_DIR))

Window = RUNTIME["FormalWindow"]
SUBJECT = "10000000-0000-0000-0000-000000000000"
SECOND = "20000000-0000-0000-0000-000000000000"
ISSUER = "http://127.0.0.1:28919/realms/" + REALM


class IdentityTest(unittest.TestCase):
    def test_realm_only_allows_code_flow_or_dedicated_service_account(self):
        worker_secrets = {entry[0]: "x" * 24 + str(i) for i, entry in enumerate(WORKERS.values())}
        values = {"ACCEPTANCE_WEB_CLIENT_SECRET": "fake-private-web-secret-001"} | worker_secrets
        manifest = realm_document("http://127.0.0.1:15173", values)
        web, *workers = manifest["clients"]
        self.assertFalse(manifest["registrationAllowed"])
        self.assertNotIn("users", manifest)
        self.assertTrue(web["standardFlowEnabled"])
        self.assertEqual(web["attributes"]["pkce.code.challenge.method"], "S256")
        self.assertEqual(web["redirectUris"], ["http://127.0.0.1:15173/login/oauth2/code/bizatlas-v2-web"])
        self.assertFalse(web["serviceAccountsEnabled"])
        self.assertEqual(set(web["optionalClientScopes"]), set().union(*BROWSER_ROLES.values()))
        self.assertNotIn("identity.organization.manage", web["optionalClientScopes"])
        for worker in workers:
            self.assertTrue(worker["serviceAccountsEnabled"])
            self.assertFalse(worker["standardFlowEnabled"])
            self.assertEqual(set(worker["optionalClientScopes"]), WORKERS[worker["clientId"]][2])
        for client in manifest["clients"]:
            self.assertFalse(client["directAccessGrantsEnabled"])
            self.assertFalse(client["fullScopeAllowed"])

    def test_realm_mount_is_readable_inside_owner_only_directory(self):
        window = Window.__new__(Window)
        window.origin = "http://127.0.0.1:15173"
        window.mode = "formal"
        window.values = {"ACCEPTANCE_WEB_CLIENT_SECRET": "fake-private-web-secret-001"} | {
            entry[0]: "x" * 24 + str(i) for i, entry in enumerate(WORKERS.values())}
        with tempfile.TemporaryDirectory() as temp, patch.object(window, "receipt"):
            window.assets = Path(temp)
            window.prepare_realm()
            path = window.assets / "realm.json"
            self.assertEqual(stat.S_IMODE(path.stat().st_mode), 0o644)
            self.assertEqual(stat.S_IMODE(window.assets.stat().st_mode), 0o700)
            digest = path.read_bytes()
            window.prepare_realm()
            self.assertEqual(path.read_bytes(), digest)
            window.assets.chmod(0o755)
            with self.assertRaises(ValueError):
                window.prepare_realm()

    def test_approved_map_is_bound_to_issuer_and_rejects_formal_probes(self):
        with tempfile.TemporaryDirectory() as temp:
            plan = Path(temp) / "approved.json"
            plan.touch(mode=0o600)
            account = {"accountId": 2, "login": "reader", "subject": SUBJECT, "roles": ["reader"]}

            def write(*accounts):
                plan.write_text(json.dumps({"issuer": ISSUER, "accounts": accounts}))

            write(account)
            self.assertEqual(approved_accounts(plan, ISSUER), [account])
            with self.assertRaises(ValueError):
                approved_accounts(plan, ISSUER.replace("28919", "26919"))
            probe = account | {"login": "cutover-probe-reader"}
            write(probe)
            self.assertEqual(approved_accounts(plan, ISSUER, formal=False), [probe])
            with self.assertRaises(ValueError):
                approved_accounts(plan, ISSUER)
            write(account, account | {"accountId": 3, "login": "owner"})
            with self.assertRaises(ValueError):
                approved_accounts(plan, ISSUER)
            write(account | {"roles": ["reader", "projection-search"]})
            with self.assertRaises(ValueError):
                approved_accounts(plan, ISSUER)

    def test_original_accounts_get_bindings_without_new_business_grants(self):
        sql = binding_sql(ISSUER, [{"accountId": 37, "login": "owner'\n", "subject": SUBJECT,
                                    "roles": ["reader", "manager"]}],
                          {"service-account-bizatlas-v2-search-projection": SECOND})
        self.assertNotIn("owner'\n", sql)
        self.assertIn("START TRANSACTION;", sql)
        self.assertTrue(sql.endswith("COMMIT;"))
        self.assertEqual(sql.count("id=37 AND status='ACTIVE'"), 3)
        self.assertEqual(sql.count("INSERT INTO bizatlas_v2_governance_sandbox_acceptance.workspace_grant"), 1)
        self.assertIn("role_code IN ('ADMIN')", sql)
        self.assertIn("cutover-probe-%", sql)
        self.assertNotIn("UPDATE", sql)


class RuntimeTest(unittest.TestCase):
    def test_formal_keycloak_discovery_allows_two_minute_cold_start(self):
        window = Window.__new__(Window)
        clock = [0]

        def sleep(seconds):
            clock[0] += seconds

        def discover(port, path, *, timeout):
            self.assertEqual((port, path), (28919, f"/realms/{REALM}/.well-known/openid-configuration"))
            self.assertGreater(timeout, 0)
            if clock[0] < 120:
                raise URLError("Realm is still importing")
            return json.dumps({"issuer": ISSUER}).encode()

        globals_ = Window.wait_http.__globals__
        with patch.object(window, "port", return_value=28919), patch.dict(globals_, {"local_http": discover}), \
             patch.object(globals_["time"], "monotonic", side_effect=lambda: clock[0]), \
             patch.object(globals_["time"], "sleep", side_effect=sleep):
            window.require_issuer()
        self.assertEqual(clock[0], 120)

    def test_formal_discovery_limits_each_request_to_remaining_startup_budget(self):
        window = Window.__new__(Window)
        clock = [0]
        timeouts = []

        def sleep(seconds):
            clock[0] += seconds

        def discover(port, path, *, timeout):
            timeouts.append(timeout)
            clock[0] += timeout
            raise TimeoutError("Realm did not respond")

        globals_ = Window.wait_http.__globals__
        with patch.object(window, "port", return_value=28919), patch.dict(globals_, {"local_http": discover}), \
             patch.object(globals_["time"], "monotonic", side_effect=lambda: clock[0]), \
             patch.object(globals_["time"], "sleep", side_effect=sleep):
            with self.assertRaises(RuntimeError):
                window.require_issuer()
        self.assertEqual(clock[0], 225)
        self.assertLess(timeouts[-1], 15)

    def test_formal_scheduler_waits_for_simulated_cold_start_and_login_render(self):
        window = Window.__new__(Window)
        window.local = True
        clock = [0]

        def sleep(seconds):
            clock[0] += seconds

        def login(port, path, *, timeout):
            self.assertEqual((port, path), (29985, "/auth/login"))
            if clock[0] < 237:
                raise URLError("Scheduler is starting")
            self.assertEqual(timeout, 15)
            clock[0] += 9
            return b"ready"

        globals_ = Window.wait_http.__globals__
        with patch.multiple(window, compose=Mock(), require_issuer=Mock(), port=Mock(return_value=29985)), \
             patch.dict(globals_, {"local_http": login}), \
             patch.object(globals_["time"], "monotonic", side_effect=lambda: clock[0]), \
             patch.object(globals_["time"], "sleep", side_effect=sleep):
            window.start_identity()
        self.assertEqual(clock[0], 247)

    def test_formal_scheduler_health_keeps_auth_login_and_fifteen_second_timeout(self):
        window = Window.__new__(Window)
        process = Window.check_http_health.__globals__["subprocess"]
        with patch.object(process, "run", return_value=Mock(returncode=0)) as run:
            self.assertTrue(window.check_http_health("xxl-job", "web-id"))
        self.assertEqual(run.call_args.args[0], ["docker", "exec", "web-id", "wget", "-T", "15",
                                               "-q", "-O", "/dev/null", "http://xxl-job:8080/auth/login"])
        self.assertEqual(run.call_args.kwargs["timeout"], 19)

    def test_only_formal_web_may_own_daily_ingress(self):
        window = Window.__new__(Window)
        window.formal = True
        self.assertTrue(window.allowed_port("web", 15173))
        self.assertFalse(window.allowed_port("gateway", 15173))
        window.formal = False
        self.assertFalse(window.allowed_port("web", 15173))
        self.assertTrue(window.allowed_port("web", 28900))

    def test_frozen_web_mount_keeps_bundle_private(self):
        freezer = runpy.run_path(str(RUNTIME_DIR.parent / "scripts" / "freeze-linux-candidate.py"))
        with tempfile.TemporaryDirectory() as temp:
            bundle = Path(temp) / "candidate"
            bundle.mkdir(mode=0o700)
            assets = bundle / "web" / "assets"
            assets.mkdir(parents=True, mode=0o700)
            index = assets.parent / "index.html"
            index.touch(mode=0o600)
            embedded = assets / "entry.js"
            embedded.touch(mode=0o600)
            freezer["prepare_web_mount"](assets.parent)
            self.assertEqual(stat.S_IMODE(bundle.stat().st_mode), 0o700)
            self.assertTrue(all(stat.S_IMODE(path.stat().st_mode) == 0o755 for path in (assets.parent, assets)))
            self.assertTrue(all(stat.S_IMODE(path.stat().st_mode) == 0o644 for path in (index, embedded)))

    def test_runtime_passes_only_the_chosen_database_credentials_to_application(self):
        window = Window.__new__(Window)
        window.supplements = set()
        window.values = {}
        for role in RUNTIME["DOMAIN_ACCOUNTS"]:
            window.values[f"ACCEPTANCE_DAILY_{role}_READ_PASSWORD"] = role + "_readonly_example_password"
            window.values[f"ACCEPTANCE_{role}_DB_PASSWORD"] = role + "_writable_example_password"
        for enabled in (False, True):
            window.runtime = {RUNTIME["WRITES"]: str(enabled).lower()}
            environment = window.local_compose_environment()
            for role in RUNTIME["DOMAIN_ACCOUNTS"]:
                self.assertEqual(environment[f"ACCEPTANCE_DAILY_{role}_USER"],
                                 role.lower() if enabled else role.lower() + "_read")
                expected = "_writable_" if enabled else "_readonly_"
                self.assertIn(expected, environment[f"ACCEPTANCE_DAILY_{role}_PASSWORD"])

    def test_controlled_start_never_binds_web_port(self):
        window = Window.__new__(Window)
        window.runtime = {}
        window.args = Mock(project="bizatlas-v2-formal")
        handlers = ("start_prerequisites", "preflight", "require_assets", "require_images",
                    "assert_reader_grants", "start_identity", "compose", "running_services", "receipt")
        with patch.multiple(window, **{name: Mock() for name in handlers}):
            window.running_services.return_value = set()
            window.up_controlled()
            self.assertTrue(window.compose.called)
            for call in window.compose.call_args_list:
                self.assertNotIn("web", call.args)
            self.assertNotIn("web", window.preflight.call_args.kwargs["services"])
            self.assertFalse(window.receipt.call_args.args[1]["writeConfigured"])


if __name__ == "__main__":
    unittest.main()
