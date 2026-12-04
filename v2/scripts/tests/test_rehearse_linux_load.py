"""验证混合负载的披露、位点与回环入口判定。"""

from importlib import import_module
import json
from pathlib import Path
import sys
import unittest
from contextlib import redirect_stderr
from io import StringIO
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
load = import_module("rehearse-linux-load")
summary = import_module("summarize-linux-acceptance")


class LinuxWindowTest(unittest.TestCase):
    def test_local_window_preserves_enterprise_defaults_and_short_runs_are_calibration(self):
        required = ["--project", "bizatlas-v2-acceptance", "--topology", "topology.json", "--credentials",
                    "credentials.json", "--output", "receipts", "--png-sha256", "1" * 64]
        workflow = ["--governance-config", "governance.json", "--env-file", "candidate.env"]
        _, enterprise = load.parse_args(required + workflow)
        self.assertEqual((7200, 20, 30), (enterprise.seconds, enterprise.workers, enterprise.requests_per_second))
        _, local = load.parse_args(required + workflow + ["--local-minutes", "30"])
        self.assertEqual((1800, 4, 8), (local.seconds, local.workers, local.requests_per_second))
        self.assertEqual(["--scope", "local"], load.Sampler(local).command[-2:])
        _, burst = load.parse_args(required + ["--local-minutes", "60", "--calibrate", "60", "--workers", "8"])
        self.assertEqual((60, 8, 60), (burst.seconds, burst.workers, burst.calibrate))
        with redirect_stderr(StringIO()), self.assertRaises(SystemExit):
            load.parse_args(required + ["--local-minutes", "30"])
        with redirect_stderr(StringIO()), self.assertRaises(SystemExit):
            load.parse_args(required + workflow + ["--local-minutes", "29"])

    def test_local_receipt_cannot_replace_enterprise_or_a_complete_steady_run(self):
        project = "bizatlas-v2-acceptance-mac"
        local = {"gateway", "web", "rocketmq", "rocketmq-nameserver"}
        result = {"project": project, "state": "PASS", "mode": "STEADY", "targetSeconds": 1800,
                  "acceptanceScope": "mac-docker-local", "readClients": 4, "durationSeconds": 1800,
                  "topologySha256": "a" * 64, "resources": {"isolationVerified": True, "elapsedSeconds": 1800},
                  "workflowCycles": {"complete": 6}, "watermarkSamples": 30, "finalRelevantEventsCaughtUp": True}
        self.assertTrue(summary.stage_pass("steady", result, project, None, local))
        self.assertFalse(summary.stage_pass("steady", result, project, None))
        self.assertFalse(summary.stage_pass("steady", result | {"mode": "CALIBRATION"}, project, None, local))
        health = {"passed": True, "project": project, "scope": "mac-docker", "profile": "local", "fullScope": True,
                  "topologySha256": "a" * 64, "services": dict.fromkeys(local, "healthy")}
        self.assertTrue(summary.stage_pass("health", health, project, None, local))
        del health["services"]["rocketmq-nameserver"]
        self.assertFalse(summary.stage_pass("health", health, project, None, local))

    def test_sse_requires_terminal_evidence_and_local_only_response(self):
        valid = {"sequence": 81, "evidence": ["one"], "model": None}

        def sse(answer, error=False):
            body = f'event:progress\r\ndata:SEARCHING\r\n\r\nevent:answer\r\ndata:{json.dumps(answer)}\r\n\r\n'
            return (body + ('event:error\ndata:{}\n\n' if error else '')).encode()

        self.assertTrue(load.assistant_answer(sse(valid)))
        self.assertFalse(load.assistant_answer(sse(valid).replace(b"SEARCHING", b"")))
        self.assertFalse(load.assistant_answer(sse(valid | {"model": {"provider": "external"}})))
        self.assertFalse(load.assistant_answer(sse(valid, error=True)))
        self.assertFalse(load.assistant_answer(sse(valid | {"evidence": []})))

    def test_watermark_keeps_maximum_physical_queue_lag_and_reports_invalid_values(self):
        data = {"watermarks": {"published": {"common": [{"nextOffset": 2, "observedEnd": 3}]},
                              "withdrawn": {"common": [{"nextOffset": 1, "observedEnd": 5}]}}}
        self.assertEqual(4, load.message_lag(data))
        data["watermarks"]["withdrawn"]["common"][0]["nextOffset"] = 6
        with self.assertRaises(ValueError):
            load.message_lag(data)

    def test_host_api_must_be_bound_to_project_gateway(self):
        record = {"Config": {"Labels": {"com.docker.compose.project": "bizatlas-v2-acceptance"}},
                  "NetworkSettings": {"Ports": {"28811/tcp": [{"HostIp": "127.0.0.1", "HostPort": "28811"}]}}}
        with patch.object(load.resources, "docker", return_value=json.dumps([record])):
            topology = {"gateway": ["gateway-id"]}
            load.binding("gateway", "http://127.0.0.1:28811", "bizatlas-v2-acceptance", topology)
            with self.assertRaises(ValueError):
                load.binding("gateway", "http://127.0.0.1:15173", "bizatlas-v2-acceptance", topology)
            with self.assertRaises(ValueError):
                load.binding("gateway", "http://127.0.0.1:28811", "another-project", topology)

    def test_disallowed_model_scope_fails_without_getting_a_token(self):
        credentials = load.Credentials("http://127.0.0.1:28819", "bizatlas-v2", {
            "users": {"assistant": {"scope": "assistant.explain assistant.model.external"}}
        })
        with patch.object(load, "fetch") as request, self.assertRaises(ValueError):
            credentials.bearer("assistant")
        request.assert_not_called()
