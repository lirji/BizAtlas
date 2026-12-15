"""Checks for formal enrollment, controlled startup and credential handover."""

import json
from pathlib import Path
import runpy
import stat
import sys
import tempfile
from types import SimpleNamespace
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


class RestartTest(unittest.TestCase):
    def test_different_running_database_blocks_stop(self):
        window = Mock(formal=True, runtime={RUNTIME["WRITES"]: "true"})
        window.source_state.return_value = {"v2WriteActivationVerifiedAt": "verified"}
        window.checked_write_handoff.return_value = {"targetDatabaseUuid": "approved"}
        window.running_services.return_value = {"mysql", "web"}
        window.target_database_uuid.return_value = "another"
        with self.assertRaisesRegex(ValueError, "MySQL 实例不一致"):
            Window.restart(window)
        window.stop.assert_not_called()

    def test_missing_full_handoff_keeps_incremental_rollout_running(self):
        window = Mock(formal=True, runtime={RUNTIME["WRITES"]: "true"})
        window.source_state.return_value = {"v2WriteActivationVerifiedAt": "verified"}
        window.checked_write_handoff.side_effect = FileNotFoundError("write-precheck.json")
        with self.assertRaises(FileNotFoundError):
            Window.restart(window)
        window.stop.assert_not_called()

    def test_insufficient_budget_keeps_running_services(self):
        window = Mock()
        window.preflight.side_effect = ValueError("预算不足")
        with self.assertRaisesRegex(ValueError, "预算不足"):
            Window.restart(window)
        window.preflight.assert_called_once_with(require_pass=True)
        window.stop.assert_not_called()

    def test_mismatched_frozen_asset_keeps_running_services(self):
        window = Mock()
        window.require_assets.side_effect = ValueError("冻结候选不匹配")
        with self.assertRaisesRegex(ValueError, "冻结候选不匹配"):
            Window.restart(window)
        window.stop.assert_not_called()
        window.up.assert_not_called()
        window.up_controlled.assert_not_called()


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
    def test_daily_budget_and_explicit_lexical_opt_in(self):
        window = Window.__new__(Window)
        window.supplements = set()
        window.runtime = {}
        window.values = {f"ACCEPTANCE_DAILY_{role}_READ_PASSWORD": role + "_readonly_example_password"
                         for role in RUNTIME["DOMAIN_ACCOUNTS"]}
        for formal, mysql, catalog in ((False, "1280m", "384m"), (True, "1792m", "640m")):
            window.formal = formal
            env = window.local_compose_environment()
            self.assertEqual(env["ACCEPTANCE_DAILY_MYSQL_LIMIT"], mysql)
            self.assertEqual(env["ACCEPTANCE_DAILY_CATALOG_LIMIT"], catalog)
            self.assertEqual(env["ACCEPTANCE_DAILY_FOCUSED_LEXICAL_ACTIVE"], "false")
        window.values["ACCEPTANCE_DAILY_FOCUSED_LEXICAL"] = "true"
        self.assertEqual(window.local_compose_environment()["ACCEPTANCE_DAILY_FOCUSED_LEXICAL_ACTIVE"], "true")
        window.values["ACCEPTANCE_DAILY_FOCUSED_LEXICAL"] = "1"
        with self.assertRaisesRegex(ValueError, "FOCUSED_LEXICAL"):
            window.local_compose_environment()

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
            if clock[0] < 365:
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
            self.assertEqual(clock[0], 375)
            self.assertIn("450", window.compose.call_args.args)

    def test_scheduler_view_preflight_before_stopping(self):
        window = Mock(formal=True, runtime={RUNTIME["WRITES"]: "true"})
        window.source_state.return_value = {"v2WriteActivationVerifiedAt": "verified"}
        window.checked_write_handoff.return_value = {"targetDatabaseUuid": "approved"}
        window.target_database_uuid.return_value = "approved"
        window.running_services.return_value = {"mysql", "web"}
        window.check_reconciliation_head.side_effect = ValueError("missing")
        with self.assertRaises(ValueError):
            Window.restart(window)
        window.stop.assert_not_called()
        for output in (b"", b"1\n2\n"):
            window.compose.return_value.stdout = output
            with self.assertRaises(ValueError):
                Window.check_reconciliation_head(window)
        self.assertIn("-ureconciliation", window.compose.call_args.args[-1])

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
        window.formal = False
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

    def test_local_assistant_features_require_write_mode_and_independent_opt_in(self):
        window = Window.__new__(Window)
        window.formal = False
        window.supplements = set()
        window.values = {}
        for role in RUNTIME["DOMAIN_ACCOUNTS"]:
            window.values[f"ACCEPTANCE_DAILY_{role}_READ_PASSWORD"] = role + "_readonly_example_password"
            window.values[f"ACCEPTANCE_{role}_DB_PASSWORD"] = role + "_writable_example_password"
        settings = ("ACCEPTANCE_DAILY_ASSISTANT_AUTOMATIC_MEMORY", "ACCEPTANCE_DAILY_ASSISTANT_REFERENCE_TASKS")
        cases = (
            (False, {}, ("false", "false")),
            (False, dict.fromkeys(settings, "true"), ("false", "false")),
            (True, {}, ("false", "false")),
            (True, {settings[0]: "true"}, ("true", "false")),
            (True, {settings[1]: "true"}, ("false", "true")),
            (True, dict.fromkeys(settings, "true"), ("true", "true")),
        )
        credentials = window.values
        for write_enabled, requested, expected in cases:
            with self.subTest(write_enabled=write_enabled, requested=requested):
                window.runtime = {RUNTIME["WRITES"]: str(write_enabled).lower()}
                window.values = credentials | requested
                environment = window.local_compose_environment()
                self.assertEqual(tuple(environment[f"{name}_ACTIVE"] for name in settings), expected)
        window.values = credentials | {settings[0]: "yes"}
        with self.assertRaisesRegex(ValueError, settings[0]):
            window.local_compose_environment()

    def test_batch_review_only_needs_write_mode_without_projection_clients(self):
        window = Window.__new__(Window)
        window.formal = False
        window.supplements = set()
        credentials = {}
        for role in RUNTIME["DOMAIN_ACCOUNTS"]:
            credentials[f"ACCEPTANCE_DAILY_{role}_READ_PASSWORD"] = role + "_readonly_example_password"
            credentials[f"ACCEPTANCE_{role}_DB_PASSWORD"] = role + "_writable_example_password"
        review = RUNTIME["BATCH_REVIEW"]
        release = "ACCEPTANCE_DAILY_BATCH_RELEASE"
        complete = {entry[0]: "candidate_example_secret_" + str(index)
                    for index, entry in enumerate(RUNTIME["BATCH_WORKERS"].values())}
        complete[release] = "true"
        for write, requested, expected in (
                (False, {review: "true"}, ("false", "false")),
                (True, {}, ("false", "false")),
                (True, {review: "true"}, ("true", "false")),
                (True, complete, ("true", "true"))):
            with self.subTest(write=write, requested=tuple(requested)):
                window.values = credentials | requested
                window.runtime = {RUNTIME["WRITES"]: str(write).lower()}
                environment = window.local_compose_environment()
                self.assertEqual((environment[RUNTIME["BATCH_REVIEW_ACTIVE"]],
                                  environment[RUNTIME["BATCH_ACTIVE"]]), expected)
        window.values = credentials | {review: "yes"}
        with self.assertRaisesRegex(ValueError, review):
            window.local_compose_environment()

    def test_batch_review_mode_is_bound_to_the_private_deployment_and_write_fence(self):
        window = Window.__new__(Window)
        window.formal = False
        window.supplements = set()
        credentials = {}
        for role in RUNTIME["DOMAIN_ACCOUNTS"]:
            credentials[f"ACCEPTANCE_DAILY_{role}_READ_PASSWORD"] = role + "_readonly_example_password"
            credentials[f"ACCEPTANCE_{role}_DB_PASSWORD"] = role + "_writable_example_password"
        mode, owner = RUNTIME["BATCH_REVIEW_MODE"], RUNTIME["BATCH_PERSONAL_OWNER"]
        for write, settings, expected in (
                (True, {}, ("ENTERPRISE", "")),
                (True, {mode: "PERSONAL", owner: "fixture-person"}, ("PERSONAL", "fixture-person")),
                (False, {mode: "PERSONAL", owner: "fixture-person"}, ("ENTERPRISE", ""))):
            with self.subTest(write=write, settings=settings):
                window.values = credentials | settings
                window.runtime = {RUNTIME["WRITES"]: str(write).lower()}
                environment = window.local_compose_environment()
                self.assertEqual((environment[mode], environment[owner]), expected)
        for settings, rejected in (
                ({mode: "legacy"}, mode),
                ({mode: "PERSONAL"}, owner),
                ({mode: "PERSONAL", owner: " fixture-person"}, owner),
                ({owner: "fixture-person"}, owner)):
            with self.subTest(settings=settings):
                window.values = credentials | settings
                with self.assertRaisesRegex(ValueError, rejected):
                    window.local_compose_environment()

    def test_controlled_start_never_binds_web_port(self):
        window = Window.__new__(Window)
        window.runtime = {}
        window.args = Mock(project="bizatlas-v2-formal")
        handlers = ("start_prerequisites", "preflight", "require_assets", "require_images",
                    "assert_reader_grants", "start_identity", "compose", "running_services", "receipt")
        schedule = Mock()
        with patch.multiple(window, **{name: Mock() for name in handlers}), \
                patch.dict(Window.up_controlled.__globals__, {"set_daily_schedule": schedule}):
            window.running_services.return_value = set()
            window.up_controlled()
            schedule.assert_called_once_with(window.mysql, False)
            self.assertTrue(window.compose.called)
            for call in window.compose.call_args_list:
                self.assertNotIn("web", call.args)
            self.assertNotIn("web", window.preflight.call_args.kwargs["services"])
            self.assertFalse(window.receipt.call_args.args[1]["writeConfigured"])

    def test_schedule_failure_still_stops_writers_and_fences_mysql(self):
        window = Window.__new__(Window)
        window.args = Mock(project="bizatlas-v2-formal")
        window.mysql = Mock(side_effect=["0", "", "1", "ON"])
        window.save_runtime = Mock()
        window.receipt = Mock()
        schedule = Mock(side_effect=ValueError("schedule error"))
        with patch.object(Window.__bases__[0], "stop_writes") as stop_processes, \
                patch.dict(Window.stop_writes.__globals__, {"set_daily_schedule": schedule}):
            with self.assertRaisesRegex(ValueError, "schedule error"):
                window.stop_writes()
        stop_processes.assert_called_once_with()
        window.mysql.assert_any_call("SET PERSIST super_read_only=ON;")
        window.save_runtime.assert_any_call({RUNTIME["FENCE"]: "true"})

    def test_process_stop_failure_still_fences_mysql_and_blocks_backup_receipt(self):
        window = Window.__new__(Window)
        window.args = Mock(project="bizatlas-v2-formal")
        window.mysql = Mock(side_effect=["0", "", "1", "ON"])
        window.save_runtime = Mock()
        window.receipt = Mock()
        with patch.object(Window.__bases__[0], "stop_writes", side_effect=RuntimeError("compose stop failed")), \
                patch.dict(Window.stop_writes.__globals__, {"set_daily_schedule": Mock()}):
            with self.assertRaisesRegex(RuntimeError, "compose stop failed"):
                window.stop_writes()
        window.mysql.assert_any_call("SET PERSIST super_read_only=ON;")
        self.assertEqual([({RUNTIME["WRITES"]: "false"},), ({RUNTIME["FENCE"]: "true"},)],
                         [call.args for call in window.save_runtime.call_args_list])
        self.assertEqual(window.receipt.call_args.args[1], {
            "project": "bizatlas-v2-formal", "superReadOnly": True, "processesStopped": False, "backupReady": False,
        })


class WriteHandoffTest(unittest.TestCase):
    def setUp(self):
        root = tempfile.TemporaryDirectory()
        self.addCleanup(root.cleanup)
        self.window = Window.__new__(Window)
        self.window.formal = True
        self.window.private = Path(root.name).resolve()
        self.window.origin = "http://127.0.0.1:15173"
        self.window.runtime = {}
        self.window.source_fence = self.window.private / "v1-write-fence"
        self.window.source_lock = self.window.private / "v1-cutover.lock"
        self.window.write_precheck = self.window.private / "write-precheck.json"
        self.window.freeze_manifest = self.window.private / "candidate.json"
        self.window.identity_receipt = self.window.private / "identity-bindings.json"
        web = self.window.private / "web-published.json"
        migration = self.window.private / "migration.json"
        self.window.args = SimpleNamespace(project="bizatlas-v2-formal", web_receipt=web, migration_receipt=migration)
        self.source = {
            "phase": "fenced", "bundle": str(self.window.private / "v2-cutover-verified"),
            "captureSha256": "a" * 64, "snapshotSha256": "b" * 64, "snapshot": "verified-snapshot.json",
            "sourceDatabaseUuid": SECOND,
        }
        self.save_source()
        self.window.save_json(web, {"project": self.window.args.project, "origin": self.window.origin,
                                    "writeConfigured": False})
        self.window.save_json(self.window.freeze_manifest, {"commit": "candidate"})
        self.window.save_json(self.window.identity_receipt, {"passed": True})
        self.window.check_controlled_writes = Mock()
        self.window.target_database_uuid = Mock(return_value=SUBJECT)
        self.window.activate_target_writes = Mock()
        self.migration = {"project": "bizatlas-v2-formal", "status": "pass", "action": "catch-up",
                          "verifiedTables": 61, "v1SnapshotSha256": self.source["snapshotSha256"],
                          "sourceDatabaseUuid": SECOND, "targetDatabaseUuid": SUBJECT}
        self.window.save_json(migration, self.migration)
        self.verify_live = Mock()
        patch_source = patch.dict(RUNTIME["V1_SOURCE"], {"verify_live_fence": self.verify_live})
        patch_source.start()
        self.addCleanup(patch_source.stop)

    def save_source(self):
        self.window.save_json(self.window.source_fence, self.source)

    def load_source(self):
        return json.loads(self.window.source_fence.read_text())

    def prepare_handoff(self):
        with patch("builtins.print"):
            self.window.precheck_writes()
        receipt = json.loads(self.window.write_precheck.read_text())
        self.source.update(phase="handoff-ready", webReceiptSha256=receipt["webReceiptSha256"],
                           precheckSha256=RUNTIME["ACCEPTANCE"]["digest"](self.window.write_precheck))
        self.save_source()
        return receipt

    def test_precheck_is_reentrant_with_same_source_snapshot_and_web(self):
        receipt = self.prepare_handoff()
        before = self.window.write_precheck.read_bytes()
        with patch("builtins.print"):
            self.window.precheck_writes()
        self.assertEqual(self.window.write_precheck.read_bytes(), before)
        self.assertEqual(receipt["sourceSnapshotSha256"], self.source["snapshotSha256"])
        self.assertEqual(receipt["targetDatabaseUuid"], SUBJECT)

    def test_source_fenced_without_handoff_cannot_activate_writes(self):
        with self.assertRaises(ValueError):
            self.window.enable_writes()
        self.assertEqual(self.load_source()["phase"], "fenced")
        self.window.activate_target_writes.assert_not_called()

    def test_source_resume_lock_excludes_write_activation(self):
        self.prepare_handoff()
        with RUNTIME["V1_SOURCE"]["owned_lock"](self.window.source_lock):
            with self.assertRaises(BlockingIOError):
                self.window.enable_writes()
        self.assertEqual(self.load_source()["phase"], "handoff-ready")
        self.window.activate_target_writes.assert_not_called()

    def test_failed_precheck_keeps_prewrite_phase_and_can_be_retried(self):
        self.prepare_handoff()
        self.window.check_controlled_writes.side_effect = RuntimeError("deployment not ready")
        with self.assertRaises(RuntimeError):
            self.window.enable_writes()
        self.assertEqual(self.load_source()["phase"], "handoff-ready")
        self.window.activate_target_writes.assert_not_called()
        self.window.check_controlled_writes.side_effect = None
        self.window.enable_writes()
        self.assertEqual(self.load_source()["phase"], "handed-off")

    def test_crash_after_source_commit_recovers_same_target(self):
        self.prepare_handoff()

        def abort():
            self.assertEqual(self.load_source()["phase"], "handed-off")
            raise KeyboardInterrupt

        self.window.activate_target_writes.side_effect = abort
        with self.assertRaises(KeyboardInterrupt):
            self.window.enable_writes()
        self.assertNotIn(RUNTIME["WRITES"], self.window.runtime)
        before = self.load_source()
        self.window.activate_target_writes.side_effect = None
        self.window.enable_writes()
        after = self.load_source()
        self.assertTrue(after.pop("v2WriteActivationVerifiedAt"))
        self.assertEqual(after, before)
        self.assertEqual(self.window.activate_target_writes.call_count, 2)
        self.assertEqual(self.verify_live.call_count, 3)

    def test_already_persisted_target_writes_skip_controlled_start_on_reentry(self):
        self.prepare_handoff()
        self.source["phase"] = "handed-off"
        self.save_source()
        self.window.runtime[RUNTIME["WRITES"]] = "true"
        self.window.check_controlled_writes.reset_mock()
        self.window.enable_writes()
        self.window.check_controlled_writes.assert_not_called()
        self.window.activate_target_writes.assert_called_once_with()

    def test_migration_receipt_requires_the_same_cutoff_database_and_61_tables(self):
        for change in ({"v1SnapshotSha256": "0" * 64}, {"targetDatabaseUuid": SECOND}, {"verifiedTables": 60}):
            self.window.save_json(self.window.args.migration_receipt, self.migration | change)
            with self.assertRaisesRegex(ValueError, "61 表"):
                self.window.precheck_writes()
        self.window.save_json(self.window.args.migration_receipt, self.migration)
        receipt = self.prepare_handoff()
        self.assertEqual(RUNTIME["ACCEPTANCE"]["digest"](self.window.args.migration_receipt),
                         receipt["migrationReceiptSha256"])
        self.window.save_json(self.window.args.migration_receipt, self.migration | {"affectedRows": 1})
        with self.assertRaisesRegex(ValueError, "交接回执"):
            self.window.enable_writes()
        self.window.activate_target_writes.assert_not_called()

    def test_first_reentry_rejects_a_reopened_v1_even_after_target_flag_is_persisted(self):
        self.prepare_handoff()
        self.source["phase"] = "handed-off"
        self.save_source()
        self.window.runtime[RUNTIME["WRITES"]] = "true"
        self.verify_live.side_effect = ValueError("V1 已重新写入")
        with self.assertRaisesRegex(ValueError, "重新写入"):
            self.window.enable_writes()
        self.window.activate_target_writes.assert_not_called()
        with self.assertRaisesRegex(ValueError, "enable-writes"):
            self.window.up()

    def test_existing_verified_restart_does_not_contact_the_v1_database(self):
        self.prepare_handoff()
        self.source.update(phase="handed-off", v2WriteActivationVerifiedAt="verified")
        self.save_source()
        self.window.runtime[RUNTIME["WRITES"]] = "true"
        self.verify_live.reset_mock()
        with patch.object(self.window, "start_prerequisites"), patch.object(self.window, "check_reconciliation_head"), \
                patch.object(Window.__bases__[0], "up") as up:
            self.window.up()
        up.assert_called_once_with()
        self.verify_live.assert_not_called()

    def test_different_evidence_directories_share_the_repository_project_lock(self):
        shared = self.window.private / "runtime"
        lock = RUNTIME["project_lock"]
        with patch.dict(lock.__globals__, {"SOURCE_RUNTIME": shared}):
            with lock(self.window.args.project):
                self.window.private = self.window.private / "other-evidence"
                with self.assertRaises(BlockingIOError), lock(self.window.args.project):
                    self.fail("同一项目不应并发进入")
                with lock("bizatlas-v2-cutover-other"):
                    pass
            self.assertEqual(stat.S_IMODE((shared / "bizatlas-v2-formal.lock").stat().st_mode), 0o600)

    def test_runtime_fsync_failure_preserves_previous_credentials(self):
        path = self.window.private / "runtime.env"
        self.window.generated = path
        self.window.save_runtime({"ACCEPTANCE_ES_READ_KEY": "old-probe-value"})
        previous = path.read_bytes()
        globals_ = Window.save_runtime.__globals__
        with patch.object(globals_["os"], "fsync", side_effect=OSError("fsync failure")):
            with self.assertRaises(OSError):
                self.window.save_runtime({"ACCEPTANCE_ES_READ_KEY": "new-probe-value"})
        self.assertEqual(path.read_bytes(), previous)
        self.assertEqual(stat.S_IMODE(path.stat().st_mode), 0o600)
        self.assertEqual(self.window.runtime["ACCEPTANCE_ES_READ_KEY"], "old-probe-value")

    def test_post_rename_sync_failure_reads_current_config_for_compensation(self):
        self.window.generated = self.window.private / "runtime.env"
        self.window.save_runtime({"ACCEPTANCE_ES_READ_KEY": "old-probe-value"})
        globals_ = Window.save_runtime.__globals__
        with patch.object(globals_["os"], "fsync", side_effect=[None, OSError("directory sync failure")]):
            with self.assertRaises(OSError):
                self.window.save_runtime({"ACCEPTANCE_ES_READ_KEY": "new-probe-value"})
        self.assertEqual(self.window.runtime["ACCEPTANCE_ES_READ_KEY"], "new-probe-value")

    def test_web_receipt_or_target_database_drift_blocks_activation(self):
        self.prepare_handoff()
        web = self.window.args.web_receipt
        original = web.read_bytes()
        web.write_bytes(original + b"\n")
        with self.assertRaises(ValueError):
            self.window.enable_writes()
        web.write_bytes(original)
        self.window.target_database_uuid.return_value = SECOND
        with self.assertRaises(ValueError):
            self.window.enable_writes()
        self.assertEqual(self.load_source()["phase"], "handoff-ready")
        self.window.activate_target_writes.assert_not_called()


if __name__ == "__main__":
    unittest.main()
