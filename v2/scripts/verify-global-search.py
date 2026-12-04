"""Measure frozen search relevance and browser-route latency through an isolated V2 gateway."""

import argparse
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
import csv
from hashlib import sha256
from importlib import import_module
import io
import json
from math import ceil
from pathlib import Path
from time import monotonic
from urllib.error import HTTPError
from urllib.parse import urlencode


release_check = import_module("verify-reference-release")
DELIVERY = Path(__file__).resolve().parents[2] / "docs/delivery"
QUERY_SUCCEEDED = "OK"
CORPORA = {
    "applicationR81": DELIVERY / "bizatlas-v2/search-evaluation-r81.json",
    "independentR81": DELIVERY / "bizatlas-v2/search-holdout-r81.json",
    "frozenR73": DELIVERY / "bizatlas-v1/business-acceptance/holdout-r73-frozen.tsv",
    "existingR80R81": DELIVERY / "bizatlas-v1/business-acceptance/answer-holdout-r81.json",
}
QUERY_SAMPLES = {
    "blankBrowse": {},
    "focusedKeyword": {"q": "EAM 维修成本"},
    "broadKeyword": {"q": "订单"},
    "filteredKeyword": {"q": "订单", "topic": "ecommerce", "type": ["FUNCTION", "UX_PATTERN"]},
}


def load_cases(path):
    raw = path.read_bytes()
    if path.suffix == ".tsv":
        rows = csv.DictReader(io.StringIO(raw.decode("utf-8")), delimiter="\t")
        cases = [{"id": row["id"], "release": 73, "question": row["question"],
                  "evidence": [value.strip() for value in row["proof_ids"].split(",")]} for row in rows]
    else:
        cases = json.loads(raw)
    return cases, sha256(raw).hexdigest()


def independent_cases(path, sequence):
    """校验本轮封存题格式。评审人独立性与业务评分仍以签收回执为准。"""
    raw = path.read_bytes()
    cases = json.loads(raw)
    if not isinstance(cases, list) or not cases:
        raise ValueError("独立题集必须是非空数组")
    ids = set()
    for case in cases:
        if not isinstance(case, dict) or not all(
            isinstance(case.get(field), str) and case[field].strip() for field in ("id", "category", "question")
        ):
            raise ValueError("每道独立题须有编号、领域和题面")
        if case["id"] in ids or type(case.get("release")) is not int or case["release"] != sequence:
            raise ValueError("独立题编号须唯一且使用同一评测发行")
        ids.add(case["id"])
        evidence = case.get("evidence")
        if not isinstance(evidence, list) or not evidence or not all(
            precise_reference(ref) for ref in evidence
        ) or len(evidence) != len(set(evidence)):
            raise ValueError("预期证据须是去重的知识 ID@版本")
    return cases, sha256(raw).hexdigest()


def precise_reference(value):
    if not isinstance(value, str):
        return False
    key, separator, version = value.partition("@")
    return (bool(separator) and len(key) <= 191 and release_check.KNOWLEDGE_ID.fullmatch(key) is not None
            and 1 <= len(version) <= 10 and version.isascii() and version.isdecimal() and not version.startswith("0"))


def request_page(fetch, sequence, query):
    params = urlencode({"view": "facets", **query}, doseq=True)
    path = f"/api/v2/search/reference/releases/{sequence}/knowledge-page?{params}"
    page = json.loads(fetch(path, "application/json", release_check.MAX_ASSET_BYTES))
    rows = page["items"]
    references = [f'{row["ref"]["id"]}@{row["ref"]["version"]}' for row in rows]
    if (page["sequence"] != sequence or page["policyEpoch"] < 1 or len(rows) > 20
            or len(rows) != len(set(references)) or page["total"] < len(rows)
            or any(row["ref"]["workspace"] != "reference" or row["ref"]["version"] < 1 for row in rows)):
        raise ValueError("搜索响应中的发行、分面分页或精确引用无效")
    return references


def evidence_ranks(expected, references):
    return {value: next((index for index, ref in enumerate(references, 1)
                         if value == ref or "@" not in value and value == ref.split("@", 1)[0]), None)
            for value in expected}


def count_hits(rows, limit):
    return sum(any(rank is not None and rank <= limit for rank in row["ranks"].values()) for row in rows)


def relevance(fetch, path):
    return score_cases(fetch, *load_cases(path))


def score_cases(fetch, cases, digest):
    rows = []
    for case in cases:
        references = request_page(fetch, case["release"], {"q": case["question"]})
        rows.append({"id": case["id"], "category": case.get("category", "frozen"),
                     "firstFour": references[:4], "ranks": evidence_ranks(case["evidence"], references)})
    by_category = {}
    for category in sorted({row["category"] for row in rows}):
        items = [row for row in rows if row["category"] == category]
        by_category[category] = {"cases": len(items), "hitAt4": count_hits(items, 4), "hitAt20": count_hits(items, 20)}
    return {"corpusSha256": digest, "cases": len(rows), "hitAt4": count_hits(rows, 4),
            "hitAt20": count_hits(rows, 20), "categories": by_category, "queries": rows}


def latency(fetch, sequence, workers, rounds):
    def sample(label):
        start = monotonic()
        try:
            items = request_page(fetch, sequence, QUERY_SAMPLES[label])
            return label, (monotonic() - start) * 1000, QUERY_SUCCEEDED if items else "EMPTY"
        except HTTPError as error:
            with error:
                return label, None, f"HTTP_{error.code}"
        except (ValueError, KeyError, TypeError, OSError) as error:
            return label, None, type(error).__name__

    warmup = {label: dict(Counter(sample(label)[2] for _ in range(2))) for label in QUERY_SAMPLES}
    start = monotonic()
    with ThreadPoolExecutor(max_workers=workers) as pool:
        observations = list(pool.map(sample, list(QUERY_SAMPLES) * rounds))
    duration = monotonic() - start
    outcomes = {}
    for label in QUERY_SAMPLES:
        rows = [row for row in observations if row[0] == label]
        success = sorted(elapsed for _, elapsed, status in rows if status == QUERY_SUCCEEDED)
        outcomes[label] = {"success": len(success), "errors": dict(Counter(status for _, _, status in rows if status != QUERY_SUCCEEDED)),
                           "millis": {f"p{p}": round(success[ceil(p * len(success) / 100) - 1], 2)
                                      for p in (50, 95, 99)} if success else {}}
    return {"release": sequence, "workers": workers, "rounds": rounds, "warmup": warmup,
            "requestsPerSecond": round(len(observations) / duration, 2), "routes": outcomes}


def quality_floor(value):
    name, separator, count = value.partition("=")
    if not separator or name not in (*CORPORA, "independent") or not count.isascii() or not count.isdecimal():
        raise argparse.ArgumentTypeError("请使用冻结题集名称=最少前四命中数")
    return name, int(count)


def gates(report, floors, p95_limit):
    checks = []
    for name, floor in floors:
        found = report["quality"][name]["hitAt4"]
        checks.append({"corpus": name, "metric": "hitAt4", "minimum": floor, "actual": found, "pass": found >= floor})
    for row in report["latency"]:
        for label, route in row["routes"].items():
            path = {"release": row["release"], "workers": row["workers"], "route": label}
            errors = sum(route["errors"].values())
            checks.append({**path, "metric": "errors", "maximum": 0, "actual": errors, "pass": errors == 0})
            if p95_limit is not None and label != "blankBrowse":
                p95 = route["millis"].get("p95")
                checks.append({**path, "metric": "p95Ms", "exclusiveMaximum": p95_limit,
                               "actual": p95, "pass": p95 is not None and p95 < p95_limit})
    return checks


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--gateway", default="http://127.0.0.1:18811")
    parser.add_argument("--release", type=int, action="append", default=[], help="可重复指定延迟测试发行")
    parser.add_argument("--workers", type=int, action="append", default=[])
    parser.add_argument("--independent-corpus", type=Path, help="只执行该本地封存题集。提供并发档位时同时测延迟")
    parser.add_argument("--rounds", type=int, default=32)
    parser.add_argument("--latency-only", action="store_true", help="复用冻结题回执，只测指定发行的尾延迟")
    parser.add_argument("--min-hit-at-four", action="append", default=[], type=quality_floor,
                        metavar="CORPUS=HITS", help="按已有参考门槛核验指定冻结题集，可重复使用")
    parser.add_argument("--max-keyword-p95-ms", type=int, help="全文和全文筛选的已登记 P95 延迟门槛")
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    if not (0 < len(args.release) <= 4 and len(args.workers) <= 4 and 1 <= args.rounds <= 250
            and all(sequence > 0 for sequence in args.release) and all(1 <= workers <= 32 for workers in args.workers)):
        parser.error("需要 1 至 4 个发行、最多 4 档并发、每档 1 至 32 个客户端及 1 至 250 轮")
    if args.independent_corpus:
        if len(args.release) != 1 or args.latency_only or any(name != "independent" for name, _ in args.min_hit_at_four):
            parser.error("独立题集需要一个发行和 independent 计分口径")
        try:
            frozen = independent_cases(args.independent_corpus, args.release[0])
        except ValueError as invalid:
            parser.error(str(invalid))
        if any(minimum > len(frozen[0]) for _, minimum in args.min_hit_at_four):
            parser.error("前四命中门槛不能超过题数")
    elif not args.workers or any(name == "independent" for name, _ in args.min_hit_at_four):
        parser.error("既有题集模式需要并发档位，independent 计分须指定独立题集")
    if (args.latency_only and args.min_hit_at_four
            or args.max_keyword_p95_ms is not None and (args.max_keyword_p95_ms < 1 or not args.workers)):
        parser.error("质量门槛需要执行冻结题集，全文延迟门槛须为正数")
    fetch = release_check.gateway_reader(args.gateway)
    report = {}
    if args.independent_corpus:
        report["quality"] = {"independent": score_cases(fetch, *frozen)}
    elif not args.latency_only:
        report["quality"] = {name: relevance(fetch, path) for name, path in CORPORA.items()}
    report["latency"] = [latency(fetch, sequence, workers, args.rounds)
                         for sequence in args.release for workers in args.workers]
    report["checks"] = gates(report, args.min_hit_at_four, args.max_keyword_p95_ms)
    with args.output.open("x", encoding="utf-8") as output:
        json.dump(report, output, ensure_ascii=False, indent=2)
        output.write("\n")
    return int(any(not check["pass"] for check in report["checks"]))


if __name__ == "__main__":
    raise SystemExit(main())
