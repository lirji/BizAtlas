"""验证混合负载的披露、位点与回环入口判定。"""

from importlib import import_module
import json
from pathlib import Path
import sys
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
load = import_module("rehearse-linux-load")


class LinuxWindowTest(unittest.TestCase):
    def test_sse_requires_terminal_evidence_and_local_only_response(self):
        valid = {"sequence": 81, "evidence": ["one"], "model": None}

        def sse(answer, error=False):
            body = f'event:progress\r\ndata:"READING"\r\n\r\nevent:answer\r\ndata:{json.dumps(answer)}\r\n\r\n'
            return (body + ('event:error\ndata:{}\n\n' if error else '')).encode()

        self.assertTrue(load.assistant_answer(sse(valid)))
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
