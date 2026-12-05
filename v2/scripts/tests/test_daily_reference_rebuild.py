import base64
from contextlib import redirect_stderr, redirect_stdout
from importlib import import_module
from io import BytesIO, StringIO
import json
from pathlib import Path
import sys
import unittest
from unittest.mock import Mock, patch


sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
release = import_module("verify-reference-release")
cards = import_module("rebuild-reference-cards")
directory = import_module("rebuild-reference-search")

PROJECT = "bizatlas-v2-cutover-sample"
KEYCLOAK = "http://127.0.0.1:29819"
AUTHORITY = "http://127.0.0.1:29814"
ELASTICSEARCH = "http://127.0.0.1:29920"
ISSUER = KEYCLOAK + "/realms/" + release.DAILY_REALM
SCOPES = {release.DAILY_SCOPE}


def jwt(**changes):
    claims = {"iss": ISSUER, "aud": ["bizatlas-v2", "account"], "azp": release.DAILY_CLIENT,
              "scope": " ".join(SCOPES)} | changes
    body = base64.urlsafe_b64encode(json.dumps(claims).encode()).decode().rstrip("=")
    return "fixture." + body + ".signature"


class DailyBaselineTest(unittest.TestCase):
    def test_rebuild_uses_scoped_client_and_refreshes_without_reusing_denied_grant(self):
        issued = [
            {"access_token": jwt(), "expires_in": 60, "token_type": "Bearer", "scope": release.DAILY_SCOPE},
            {"access_token": jwt(scope=release.DAILY_SCOPE + " catalog.read"), "expires_in": 60,
             "token_type": "Bearer", "scope": release.DAILY_SCOPE},
            {"access_token": jwt(jti="renewed"), "expires_in": 60, "token_type": "Bearer", "scope": release.DAILY_SCOPE},
        ]
        identity = cards.DailyRebuildIdentity(release, ISSUER, "local-test-secret-without-value")
        with patch.object(cards, "monotonic", side_effect=[0, 1, 45, 46]), patch.object(
                identity.opener, "open", side_effect=[BytesIO(json.dumps(value).encode()) for value in issued]) as request:
            first = identity()
            self.assertEqual(first, identity())
            with self.assertRaisesRegex(RuntimeError, "要求用途"):
                identity()
            self.assertEqual(jwt(jti="renewed"), identity())
            self.assertEqual(3, request.call_count)
            outgoing = request.call_args.args[0]
            self.assertEqual(ISSUER + "/protocol/openid-connect/token", outgoing.full_url)
            self.assertEqual(b"grant_type=client_credentials&scope=knowledge.projection.rebuild", outgoing.data)
            client_credential = base64.b64decode(outgoing.headers["Authorization"].removeprefix("Basic ")).decode()
            self.assertEqual(release.DAILY_CLIENT, client_credential.split(":")[0])

    def test_daily_token_rejects_acceptance_issuer_and_other_audience(self):
        with self.assertRaises(ValueError):
            release.daily_token_claims(jwt(iss=KEYCLOAK + "/realms/bizatlas-v2"), ISSUER)
        with self.assertRaises(ValueError):
            release.daily_token_claims(jwt(aud="elsewhere"), ISSUER)

    def test_rebuild_checks_project_ports_and_refuses_active_writer(self):
        project = object.__new__(release.ReferenceProject)
        project.instances = []
        env = {"BIZATLAS_V2_AUTHORITY_DB_USER": "authority_read", "BIZATLAS_V2_AUTHORITY_GOVERNANCE_ENABLED": "false",
               "BIZATLAS_V2_GOVERNANCE_RELAY_CONTINUOUS": "false"}
        with patch.object(project, "running", return_value=[]), patch.object(project, "check_port") as port, patch.object(
                project, "environment", side_effect=lambda _, name: env[name]):
            project.require_rebuild_window(ELASTICSEARCH, AUTHORITY)
            self.assertEqual([("elasticsearch", ELASTICSEARCH, "9200/tcp"), ("authority", AUTHORITY, "18814/tcp")],
                             [call.args for call in port.call_args_list])
            env["BIZATLAS_V2_GOVERNANCE_RELAY_CONTINUOUS"] = "true"
            with self.assertRaisesRegex(ValueError, "受控只读"):
                project.require_rebuild_window(ELASTICSEARCH, AUTHORITY)

    def test_daily_namespace_cannot_use_legacy_unbound_paths(self):
        with patch.object(sys, "argv", ["tool", "--authority", AUTHORITY, "--origin", ELASTICSEARCH,
                                       "--namespace", "daily", "--sequence", "81", "--expected", "2327"]), redirect_stderr(StringIO()):
            with self.assertRaises(SystemExit):
                cards.main()
        snapshot = {"sequence": 81, "sourceSha256": "a" * 64,
                    "modules": [{"key": "module.sample.first", "topic": "sample", "title": "构拟目录", "summary": "构拟摘要"}]}
        with patch.object(sys, "argv", ["tool", "sample.json", "--origin", ELASTICSEARCH, "--namespace", "daily"]), patch.object(
                Path, "read_bytes", return_value=json.dumps(snapshot).encode()), redirect_stderr(StringIO()):
            with self.assertRaises(SystemExit):
                directory.main()

    def test_daily_directory_validates_frozen_input_and_reads_back_alias(self):
        snapshot = {"sequence": 81, "sourceSha256": "a" * 64,
                    "modules": [{"key": "module.sample.first", "topic": "sample", "title": "构拟目录", "summary": "构拟摘要"}]}
        raw = json.dumps(snapshot).encode()
        commands = []
        installed = set()

        class Engine:
            def send(self, method, path, body=None, **options):
                commands.append((method, path))
                if method == "PUT":
                    installed.add(path[1:])
                if path == "/_aliases":
                    return {"acknowledged": True}
                if path.startswith("/_alias/"):
                    return {} if options.get("missing") else {index: {} for index in installed}
                if path.endswith("/_count"):
                    return {"count": 1}
                return {"items": [{}]}

        args = ["tool", "catalog.json", "--origin", ELASTICSEARCH, "--namespace", "daily", "--daily-project", PROJECT]
        project = Mock()
        output = StringIO()
        with patch.object(sys, "argv", args), patch.object(Path, "read_bytes", return_value=raw), patch.object(
                directory, "Elasticsearch", return_value=Engine()), patch.object(release, "ReferenceProject",
                                                                               return_value=project), redirect_stdout(output):
            directory.main()
        self.assertEqual("bizatlas-v2-daily-reference-r81", json.loads(output.getvalue())["alias"])
        self.assertEqual([((ELASTICSEARCH,), {}), ((ELASTICSEARCH,), {})], project.require_rebuild_window.call_args_list)
        project.verify_catalog_source.assert_called_once_with(directory.sha256(raw).hexdigest())
        self.assertEqual(("GET", "/bizatlas-v2-daily-reference-r81/_count"), commands[-1])


if __name__ == "__main__":
    unittest.main()
