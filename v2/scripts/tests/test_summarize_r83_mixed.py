"""分组负载只统计实际发出的业务请求，SSE、失败和漏发分别计量。"""

from importlib import import_module
import json
from pathlib import Path
import sys
from tempfile import TemporaryDirectory
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
report = import_module("summarize-r83-mixed")


class MixedReportTest(unittest.TestCase):
    def setUp(self):
        self.phase = dict(name="pilot", clients=4, rate=8, seconds=32, wall=32, count=3,
                          lost=254, sseLost=7, errors={"http": 1})
        self.samples = [
            dict(phase="pilot", client=0, slot=2, route="focused", ms=600, at=1, error=""),
            dict(phase="pilot", client=0, slot=4, route="broad", ms=304, at=2, error="http"),
            dict(phase="pilot", client=11, slot=0, route="sse", ms=100, at=.05, error=""),
        ]

    def test_separates_sse_errors_and_unissued_reads(self):
        result = report.phase_report(self.phase, self.samples)
        self.assertEqual(1 / 32, result["readRps"])
        self.assertEqual(254, result["missedReads"])
        self.assertEqual(1, result["failures"])
        self.assertEqual({}, result["routes"]["broad"]["ms"])
        self.assertEqual(1, result["routes"]["sse"]["sent"])
        self.assertIn("focused", result["missingOrSlowKeywords"])
        self.assertIn("hot0", result["missingOrSlowKeywords"])

    def test_rejects_misleading_timing_slots_and_routes(self):
        for change in ({"wall": 99}, {"seconds": 31}, {"lost": 0}, {"sseLost": 0}, {"errors": {}}):
            with self.subTest(change=change), self.assertRaises(ValueError):
                report.phase_report(self.phase | change, self.samples)
        for change in ({"client": 8}, {"slot": -1}, {"route": "sse"}, {"ms": float("nan")}, {"at": 34}):
            with self.subTest(change=change), self.assertRaises(ValueError):
                report.phase_report(self.phase, [self.samples[0] | change, *self.samples[1:]])
        with self.assertRaises(ValueError):
            report.phase_report(self.phase, [self.samples[0], self.samples[0], self.samples[-1]])

    def test_recent_hits_are_already_counted_as_primary_misses(self):
        with TemporaryDirectory() as temp:
            folder = Path(temp)
            for point, counts in (("before", (5, 3, 1)), ("after", (8, 10, 5))):
                hits, misses, recent = counts
                (folder / f"authority.steady{point}.snapshot").write_text(
                    f"cache.gets.hit {hits} 0\ncache.gets.miss {misses} 0\ncache.recent.hit {recent} 0\n"
                    "membership 2 0\nfacets 2 0\nsummaries 2 0\n")
            self.assertEqual(.7, report.cache_delta(folder, "steady")["reuseFraction"])
            after = folder / "authority.steadyafter.snapshot"
            after.write_text(after.read_text().replace("hit 8", "hit 0"))
            with self.assertRaises(ValueError):
                report.cache_delta(folder, "steady")

    def test_nearest_rank_and_hot_rotation(self):
        self.assertEqual({"p50": 10, "p95": 19, "p99": 20}, report.metrics(range(1, 21)))
        self.assertEqual([f"hot{i}" for i in range(8)],
                         [report.expected_route(0, i) for i in (8, 10, 12, 14, 24, 26, 28, 30)])

    def test_growth_requires_synthetic_gateway_matches(self):
        with TemporaryDirectory() as temp:
            folder = Path(temp)
            run = dict(runId="r", release=83, policyEpoch=83, sourceSqlSha256="a", scale="growth")
            growth = dict(run, before=dict(released=2407, workspaceVersions=3000),
                          after=dict(released=3611, workspaceVersions=5408, fixtureHistorical=1204),
                          syntheticItems=1204, documentDigest="b")
            (folder / "es-index.json").write_text(json.dumps(dict(count=2407, documentDigest="a")))
            (folder / "growth.json").write_text(json.dumps(growth))
            receipt = folder / "growth-readback.json"
            receipt.write_text(json.dumps(dict(browseTotal=3611, fixtureMatches=0, matchTotal=1204)))
            with self.assertRaises(ValueError):
                report.inventory(folder, run)
            receipt.write_text(json.dumps(dict(browseTotal=3611, fixtureMatches=20, matchTotal=1204)))
            self.assertEqual(3611, report.inventory(folder, run)["items"])
            with self.assertRaises(ValueError):
                report.inventory(folder, run | {"runId": "other"})

    def test_resource_gaps_and_cleanup_binding(self):
        with TemporaryDirectory() as temp:
            folder = Path(temp)
            run = dict(runId="r", mysqlContainer="mysql")
            cleanup = dict(runId="r", containerId="mysql", remainingContainers=0, anonymousVolumeAbsent=True)
            (folder / "mysql-cleanup.json").write_text(json.dumps(cleanup))
            sample = dict(mysql="700.4MiB / 900MiB 4.5%", state="0 false")
            (folder / "resource.jsonl").write_text("\n".join(json.dumps(row) for row in [
                dict(sample, at=1), {"error": "timeout"}, dict(sample, at=54, state="1 false")]))
            result = report.resources(folder, run)
            self.assertEqual(53, result["maxGapSeconds"])
            self.assertEqual(1, result["sampleErrors"])
            self.assertTrue(result["restartOrOomObserved"])
            with self.assertRaises(ValueError):
                report.resources(folder, run | {"mysqlContainer": "other"})
