"""Regression tests for the read-only V2 resource preflight."""

import importlib.util
import io
import json
import tempfile
from pathlib import Path
import unittest
from unittest.mock import patch


SCRIPT = Path(__file__).resolve().parents[1] / "sample-runtime-topology.py"
SPEC = importlib.util.spec_from_file_location("sample_runtime_topology", SCRIPT)
runtime = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(runtime)

MIB = runtime.MIB


class ResourcePreflightTest(unittest.TestCase):
    def test_plan_reports_both_cpu_and_memory_shortfalls(self):
        stream = io.StringIO()
        metrics = {"other": {"workingSetBytes": 400 * MIB}}
        with patch.object(runtime, "capacity", return_value=(900 * MIB, 4)), \
                patch.object(runtime, "docker", return_value="other"), \
                patch.object(runtime, "usage", return_value=metrics):
            self.assertFalse(runtime.preflight(stream, {}, set(), 500 * MIB, 50 * MIB, 8))
        receipt = json.loads(stream.getvalue())
        self.assertEqual(receipt["scope"], "planned-budget")
        self.assertEqual(receipt["requiredBytes"], 950 * MIB)
        self.assertEqual(receipt["violations"], [
            {"check": "dockerMemory", "shortfallBytes": 50 * MIB},
            {"check": "dockerCpus", "available": 4, "minimum": 8},
        ])

    def test_running_topology_counts_candidate_limit_once(self):
        stream = io.StringIO()
        topology = {"candidate": ["rocketmq", "xxl-job"]}
        metrics = {"candidate": {"workingSetBytes": 120 * MIB}, "other": {"workingSetBytes": 200 * MIB}}
        candidate = {"candidate": {"memoryLimitBytes": 400 * MIB}}
        with patch.object(runtime, "capacity", return_value=(650 * MIB, 8)), \
                patch.object(runtime, "docker", return_value="candidate\nother"), \
                patch.object(runtime, "usage", return_value=metrics), \
                patch.object(runtime, "state", return_value=candidate), \
                patch.object(runtime, "isolation_violations", return_value=[]):
            self.assertTrue(runtime.preflight(stream, topology, {"rc"}, 0, 50 * MIB, 8))
        receipt = json.loads(stream.getvalue())
        self.assertEqual(receipt["otherWorkingSetBytes"], 200 * MIB)
        self.assertEqual(receipt["candidateMemoryLimitBytes"], 400 * MIB)
        self.assertTrue(receipt["passed"])

    def test_foreign_project_and_network_members_are_rejected(self):
        containers = {"id": "candidate", "project": "shared", "service": "unrelated", "mode": "host",
                      "networks": {"shared_network": {"NetworkID": "net"}},
                      "ports": {"18811/tcp": [{"HostIp": "0.0.0.0"}]}, "privileged": False}
        networks = {"id": "net", "project": "shared", "containers": {"candidate": {}, "other": {}}}
        with patch.object(runtime, "docker", side_effect=[json.dumps(containers), json.dumps(networks)]):
            violations = runtime.isolation_violations({"candidate": ["gateway"]}, {"rc"})
        self.assertEqual([entry["check"] for entry in violations],
                         ["containerProject", "containerService", "containerPublicPort", "containerNetworkMode",
                          "isolatedNetwork"])
        self.assertEqual(violations[-1]["outsideContainerIds"], ["other"])

    def test_application_cannot_reuse_the_same_container_as_another_role(self):
        profiles = {role: [role] for role in runtime.APPLICATIONS.keys() | runtime.DEPENDENCIES}
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "topology.json"
            path.write_text(json.dumps(profiles))
            def resolve(*args):
                return "gateway" if args[-1] == "catalog" else args[-1]
            with patch.object(runtime, "docker", side_effect=resolve):
                with self.assertRaisesRegex(ValueError, "应用必须单独登记"):
                    runtime.read_topology(path)

    def test_unlimited_container_is_rejected_and_restarted_candidate_aborts_preflight(self):
        topology = {"candidate": ["gateway"]}
        candidate = {"candidate": {"memoryLimitBytes": 0}}
        metrics = {"candidate": {"workingSetBytes": 120 * MIB}}
        with patch.object(runtime, "capacity", return_value=(900 * MIB, 8)), \
                patch.object(runtime, "docker", return_value="candidate"), \
                patch.object(runtime, "usage", return_value=metrics), \
                patch.object(runtime, "state", return_value=candidate) as state, \
                patch.object(runtime, "isolation_violations", return_value=[]):
            stream = io.StringIO()
            self.assertFalse(runtime.preflight(stream, topology, {"rc"}, 0, 50 * MIB, 8))
            self.assertEqual(json.loads(stream.getvalue())["violations"],
                             [{"check": "containerMemoryLimit", "containerIds": ["candidate"]}])
            state.side_effect = [candidate, {"candidate": {"memoryLimitBytes": 0, "restartCount": 1}}]
            with self.assertRaisesRegex(ValueError, "配置变化"):
                runtime.preflight(io.StringIO(), topology, {"rc"}, 0, 50 * MIB, 8)


    def test_window_completes_only_while_candidate_state_stays_stable(self):
        topology = {"candidate": ["gateway"]}
        candidate = {"candidate": {"memoryLimitBytes": 400 * MIB, "cpuQuota": 100000}}
        metrics = {"candidate": {"workingSetBytes": 120 * MIB}}
        with patch.object(runtime, "capacity", return_value=(900 * MIB, 8)), \
                patch.object(runtime, "usage", return_value=metrics), \
                patch.object(runtime.time, "monotonic", side_effect=[10, 11, 20]), \
                patch.object(runtime, "state", return_value=candidate) as state:
            output = io.StringIO()
            runtime.sample(output, topology, 1, 1)
            events = [json.loads(line) for line in output.getvalue().splitlines()]
            self.assertEqual([event["event"] for event in events], ["start", "sample", "complete"])
            self.assertEqual(events[0]["durationSeconds"], 1)
            self.assertEqual(events[-1]["peakSampledWorkingSetBytes"], 120 * MIB)
            self.assertFalse(events[-1]["isolationVerified"])

            state.side_effect = [candidate, {"candidate": {"memoryLimitBytes": 400 * MIB, "cpuQuota": 50000}}]
            interrupted = io.StringIO()
            with self.assertRaisesRegex(ValueError, "配额变化"):
                runtime.sample(interrupted, topology, 1, 1)
            self.assertNotIn('"complete"', interrupted.getvalue())


    def test_isolated_sampling_rechecks_every_observation(self):
        topology = {"candidate": ["catalog"]}
        candidate = {"candidate": {"memoryLimitBytes": 400 * MIB}}
        metrics = {"candidate": {"workingSetBytes": 120 * MIB}}
        violation = {"check": "isolatedNetwork", "networkId": "shared"}
        with patch.object(runtime, "capacity", return_value=(900 * MIB, 8)), \
                patch.object(runtime, "state", return_value=candidate), \
                patch.object(runtime, "usage", return_value=metrics), \
                patch.object(runtime.time, "monotonic", side_effect=[10, 11]), \
                patch.object(runtime.time, "sleep"), \
                patch.object(runtime, "isolation_violations", side_effect=[[], [violation]]):
            output = io.StringIO()
            with self.assertRaisesRegex(ValueError, "候选隔离"):
                runtime.sample(output, topology, 10, 1, {"rc"})
            events = [json.loads(line) for line in output.getvalue().splitlines()]
            self.assertEqual([event["event"] for event in events], ["start", "sample", "rejected"])
            self.assertEqual(events[-1]["violations"], [violation])

    def test_valid_isolated_ports_and_compose_identity(self):
        containers = {"id": "candidate", "project": "rc", "service": "catalog-service", "mode": "rc_default",
                      "networks": {"rc_default": {"NetworkID": "net"}}, "privileged": False,
                      "ports": {"18812/tcp": [{"HostIp": "::1"}, {"HostIp": "127.0.0.1"}], "9999/tcp": None}}
        networks = {"id": "net", "project": "rc", "containers": {"candidate": {}}}
        with patch.object(runtime, "docker", side_effect=[json.dumps(containers), json.dumps(networks)]):
            self.assertEqual(runtime.isolation_violations({"candidate": ["catalog"]}, {"rc"}), [])


if __name__ == "__main__":
    unittest.main()
