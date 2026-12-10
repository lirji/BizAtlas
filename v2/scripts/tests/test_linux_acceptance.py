"""Regression tests for the isolated scheduler bootstrap."""

import json
from http.client import RemoteDisconnected
from pathlib import Path
import runpy
from types import SimpleNamespace
import tempfile
import unittest
from unittest.mock import Mock, patch


RUNTIME = runpy.run_path(Path(__file__).resolve().parents[2] / "runtime" / "linux-acceptance.py")
WINDOW = RUNTIME["Window"]
OBSERVED_JOBS = ("referenceReconciliationConsume\t2\tNONE\t0\tFIRST\n"
                 "referenceReconciliationDispatch\t1\tNONE\t0\tSHARDING_BROADCAST\n")


class RocketRouteTest(unittest.TestCase):
    def test_route_allows_the_actual_rocketmq_numeric_broker_keys(self):
        report = (
            '{"brokerDatas":[{"brokerAddrs":{0:"broker:10911"}}],\n'
            '"queueDatas" : [{"readQueueNums":4,"writeQueueNums":4}]}')
        self.assertEqual(RUNTIME["topic_queues"](report), [{"readQueueNums": 4, "writeQueueNums": 4}])
        with self.assertRaises(ValueError):
            RUNTIME["topic_queues"]('{"brokerDatas":[]}')


class ReadinessProbeTest(unittest.TestCase):
    def test_oci_index_uses_the_frozen_platform_manifest_when_container_reports_config_id(self):
        window = WINDOW.__new__(WINDOW)
        window.local = True
        service = {"platform": "linux/arm64"}
        container = {"Image": "sha256:config", "ImageManifestDescriptor": {"digest": "sha256:manifest"}}
        window.docker = Mock(return_value=SimpleNamespace(
            returncode=0, stdout=b'[{"Descriptor":{"digest":"sha256:manifest"}}]'))
        self.assertTrue(window.running_image_matches(service, container, "sha256:frozen-index"))
        window.docker.assert_called_once_with(
            "image", "inspect", "--platform", "linux/arm64", "sha256:frozen-index", capture=True, quiet_errors=True)
        container["ImageManifestDescriptor"]["digest"] = "sha256:unapproved"
        self.assertFalse(window.running_image_matches(service, container, "sha256:frozen-index"))

    def test_local_start_groups_cover_all_applications_including_web(self):
        groups = RUNTIME["LOCAL_START_GROUPS"]
        ordered = [name for group in groups for name in group]
        self.assertCountEqual(ordered, RUNTIME["APPLICATIONS"])
        self.assertEqual(groups[-1], ("gateway", "web"))

    def test_local_forwarder_may_close_connection_before_service_is_ready(self):
        window = WINDOW.__new__(WINDOW)
        with patch.object(window, "port", return_value=28819), \
             patch.dict(WINDOW.wait_http.__globals__, {"local_http": Mock(
                 side_effect=[RemoteDisconnected(), b"ready"])}), patch.object(RUNTIME["time"], "sleep"):
            self.assertEqual(window.wait_http("keycloak", "/ready"), b"ready")

    def test_original_acceptance_retains_forty_readiness_attempts(self):
        window = WINDOW.__new__(WINDOW)
        service = Mock(side_effect=ConnectionRefusedError)
        with patch.object(window, "port", return_value=28819), \
             patch.dict(WINDOW.wait_http.__globals__, {"local_http": service}), \
             patch.object(RUNTIME["time"], "sleep") as sleep:
            with self.assertRaises(RuntimeError):
                window.require_issuer()
        self.assertEqual(service.call_count, 40)
        self.assertEqual(sleep.call_count, 40)
        self.assertEqual(sleep.call_args.args, (2,))


    def test_original_scheduler_retains_startup_attempts_and_health_timeouts(self):
        window = WINDOW.__new__(WINDOW)
        window.local = True
        with patch.multiple(window, compose=Mock(), require_issuer=Mock(), wait_http=Mock()):
            window.start_identity()
            window.wait_http.assert_called_once_with("xxl-job", "/auth/login", attempts=120, budget_seconds=None)
        with patch.object(RUNTIME["subprocess"], "run", return_value=Mock(returncode=0)) as run:
            self.assertTrue(window.check_http_health("xxl-job", "web-id"))
        self.assertEqual(run.call_args.args[0][5], "4")
        self.assertEqual(run.call_args.kwargs["timeout"], 8)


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


class LocalDependencyCacheTest(unittest.TestCase):
    def test_frozen_application_cache_reads_the_jar_from_the_image(self):
        window = WINDOW.__new__(WINDOW)
        image = "bizatlas-v2-acceptance/graph-projection:fixture"
        jar = "a" * 64
        config = {"User": "10001:10001", "Entrypoint": ["/opt/bizatlas/acceptance"],
                  "Labels": {"io.bizatlas.artifact-sha256": jar}}
        state = {"Os": "linux", "Architecture": "arm64", "Config": config, "Id": "image-id"}
        metadata = SimpleNamespace(stdout=json.dumps([state]).encode())
        good = SimpleNamespace(stdout=(jar + "  /opt/bizatlas/service.jar\n").encode())
        bad = SimpleNamespace(stdout=("0" * 64 + "  /opt/bizatlas/service.jar\n").encode())
        with patch.object(window, "docker", side_effect=[metadata, good, metadata, bad]):
            self.assertTrue(window.verify_cached_application(image, "linux/arm64", jar)["verifiedInsideContainer"])
            self.assertIsNone(window.verify_cached_application(image, "linux/arm64", jar))

    def test_cache_requires_resolved_digest_and_matching_platform(self):
        window = WINDOW.__new__(WINDOW)
        window.local = True
        window.args = SimpleNamespace(reuse_dependencies=True)
        window.config = {"services": {
            "minio": {"image": "bizatlas-v2-acceptance/minio:arm64"},
            "mysql": {"image": "mysql:8.4.11"},
            "redis": {"image": "redis:7.4.12-alpine"},
        }}
        native = {"Os": "linux", "Architecture": "arm64", "RepoDigests": ["repo@sha256:expected"], "Id": "expected"}

        def inspected(image):
            return SimpleNamespace(stdout=json.dumps([image]).encode())

        replies = [inspected(native | {"Id": RUNTIME["LOCAL_MINIO_ID"]}), None, inspected(native),
                   inspected(native | {"RepoDigests": []}), None, inspected(native)]
        with patch.object(window, "docker", side_effect=replies) as docker:
            dependencies = window.prepare_dependencies("linux/arm64")
        self.assertEqual(dependencies["mysql:8.4.11"]["source"], "local-cache")
        self.assertEqual(dependencies["redis:7.4.12-alpine"]["source"], "registry")
        self.assertEqual([call.args for call in docker.call_args_list if call.args[0] == "pull"],
                         [("pull", "--platform", "linux/arm64", "redis:7.4.12-alpine")])
