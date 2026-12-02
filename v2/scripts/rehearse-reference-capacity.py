"""Measure authenticated R81 mixed reads through an isolated V2 gateway."""

import argparse
from concurrent.futures import ThreadPoolExecutor
from hashlib import sha256
import json
import math
from pathlib import Path
import sys
from time import monotonic
from urllib.error import HTTPError
from urllib.parse import urlencode

# The existing release check applies the same local-only and no-redirect token boundary.
from importlib import import_module

release_check = import_module("verify-reference-release")


def checks(asset_digest):
    module = "module.manufacturing.plm-change"
    root, target = "cap.plm.engineering-change@1", "scn.p2m.bom-route@1"
    graph_query = urlencode({"root": root, "target": target})
    search_query = urlencode({"q": "EAM 备件 保留 释放 安全库存", "limit": 4})
    return {
        "catalog": (
            f"/api/v2/catalog/releases/81/modules/{module}", "application/json", 64 * 1024,
            lambda data: data["sequence"] == 81 and data["moduleKey"] == module,
        ),
        "search": (
            f"/api/v2/search/reference/releases/81/knowledge?{search_query}", "application/json", 256 * 1024,
            lambda data: data["sequence"] == 81 and any("eam" in ref["knowledgeId"] for ref in data["references"]),
        ),
        "graph": (
            f"/api/v2/graph/reference/releases/81/path?{graph_query}", "application/json", 256 * 1024,
            lambda data: data["sequence"] == 81 and any(
                len(route["edges"]) == 2 and route["nodes"][0]["ref"] == root and route["nodes"][-1]["ref"] == target
                for route in data["paths"]
            ),
        ),
        "png": (
            "/api/v2/resources/reference/releases/81/knowledge/check.plm.engineering-change/1/images/plm-engineering-change-v1",
            "image/png", release_check.MAX_ASSET_BYTES, lambda data: sha256(data).hexdigest() == asset_digest,
        ),
    }


def measure(options):
    fetch = release_check.gateway_reader(options.gateway)
    suite = checks(options.png_sha256)

    def sample(name):
        path, media_type, limit, valid = suite[name]
        start = monotonic()
        try:
            data = fetch(path, media_type, limit)
            elapsed = (monotonic() - start) * 1000
            outcome = "OK" if valid(json.loads(data) if media_type == "application/json" else data) else "MISMATCH"
            return name, elapsed, outcome
        except HTTPError as error:
            with error:
                return name, (monotonic() - start) * 1000, f"HTTP_{error.code}"
        except (OSError, ValueError, KeyError, IndexError, TypeError) as error:
            return name, (monotonic() - start) * 1000, type(error).__name__

    for name in list(suite) * 2:
        result = sample(name)
        if result[2] != "OK":
            raise RuntimeError(f"预热未通过 · {name} {result[2]}")
    start = monotonic()
    with ThreadPoolExecutor(max_workers=options.workers) as executor:
        observations = list(executor.map(sample, list(suite) * options.rounds))
    duration = monotonic() - start
    result = {"release": 81, "workers": options.workers, "observations": len(observations),
              "durationSeconds": round(duration, 3), "requestsPerSecond": round(len(observations) / duration, 2),
              "routes": {}}
    failures = 0
    for name in suite:
        rows = [(ms, outcome) for route, ms, outcome in observations if route == name]
        success = sorted(ms for ms, outcome in rows if outcome == "OK")
        errors = sorted(outcome for _, outcome in rows if outcome != "OK")
        failures += len(errors)
        result["routes"][name] = {"success": len(success), "errors": {error: errors.count(error) for error in sorted(set(errors))},
            "millis": {f"p{percentile}": round(success[math.ceil(percentile * len(success) / 100) - 1], 2)
                       for percentile in (50, 95, 99)} if success else {}}
    return result, failures


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--gateway", default="http://127.0.0.1:18811")
    parser.add_argument("--png-sha256", required=True)
    parser.add_argument("--workers", type=int, default=16)
    parser.add_argument("--rounds", type=int, default=64)
    parser.add_argument("--output", type=Path, required=True)
    options = parser.parse_args()
    if not release_check.SHA256.fullmatch(options.png_sha256) or not (1 <= options.workers <= 32 and 1 <= options.rounds <= 250):
        parser.error("需要已核验的 PNG 摘要、1 至 32 个客户端及 1 至 250 轮")
    result, failures = measure(options)
    report = json.dumps(result, ensure_ascii=False, indent=2) + "\n"
    options.output.write_text(report, encoding="utf-8")
    print(report, end="")
    return int(failures != 0)


if __name__ == "__main__":
    sys.exit(main())
