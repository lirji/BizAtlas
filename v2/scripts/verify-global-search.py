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
from typing import NamedTuple, Optional
from urllib.error import HTTPError
from urllib.parse import urlencode


release_check = import_module("verify-reference-release")
DELIVERY = Path(__file__).resolve().parents[2] / "docs/delivery"
QUERY_SUCCEEDED = "OK"
PAGE_SIZE = 20
MAX_DIAGNOSTIC_DEPTH = 500
MAX_EXACT_VERSION = 4_294_967_295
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
            and 1 <= len(version) <= 10 and version.isascii() and version.isdecimal() and not version.startswith("0")
            and int(version) <= MAX_EXACT_VERSION)


class SearchPage(NamedTuple):
    references: list[str]
    policy_epoch: int
    total: int
    cursor: Optional[str]


def read_page(fetch, sequence, query, cursor=None):
    params = {"view": "facets", **query}
    if cursor is not None:
        params["cursor"] = cursor
    path = f"/api/v2/search/reference/releases/{sequence}/knowledge-page?" + urlencode(params, doseq=True)
    page = json.loads(fetch(path, "application/json", release_check.MAX_ASSET_BYTES))
    rows = page["items"]
    references = [f'{row["ref"]["id"]}@{row["ref"]["version"]}' for row in rows]
    if (type(page["sequence"]) is not int or page["sequence"] != sequence
            or type(page["policyEpoch"]) is not int or page["policyEpoch"] < 1
            or type(page["total"]) is not int or page["total"] < len(rows)
            or len(rows) > PAGE_SIZE or len(rows) != len(set(references))
            or any(row["ref"]["workspace"] != "reference" or type(row["ref"]["version"]) is not int for row in rows)
            or not all(precise_reference(ref) for ref in references)):
        raise ValueError("搜索响应中的发行、分面分页或精确引用无效")
    return SearchPage(references, page["policyEpoch"], page["total"], page.get("nextCursor"))


def request_page(fetch, sequence, query):
    return read_page(fetch, sequence, query).references


def diagnostic_references(fetch, sequence, query, first, depth):
    """只沿当前角色的同一授权选集续页，遇到策略变化或游标失效就放弃本轮诊断。"""
    page = first
    ranked = []
    references_seen = set()
    cursors_seen = set()
    while True:
        expected = min(PAGE_SIZE, first.total - len(ranked))
        if (page.policy_epoch != first.policy_epoch or page.total != first.total
                or len(page.references) != expected or references_seen.intersection(page.references)):
            raise ValueError("诊断分页的策略、总数或精确引用发生变化")
        ranked.extend(page.references)
        references_seen.update(page.references)
        more = len(ranked) < first.total
        if more:
            if not isinstance(page.cursor, str) or not 0 < len(page.cursor) <= 240 or page.cursor in cursors_seen:
                raise ValueError("诊断分页缺少有效续页游标")
        elif page.cursor is not None:
            raise ValueError("诊断分页已遍历完授权选集，仍收到续页游标")
        if not more or len(ranked) >= depth:
            return ranked[:depth]
        cursors_seen.add(page.cursor)
        page = read_page(fetch, sequence, query, page.cursor)


def evidence_ranks(expected, references):
    return {value: next((index for index, ref in enumerate(references, 1)
                         if value == ref or "@" not in value and value == ref.split("@", 1)[0]), None)
            for value in expected}


def evidence_read_status(fetch, sequence, reference):
    """用搜索同一令牌打开精确正文，仅保留状态与版本核对结果。"""
    key, version = reference.split("@")
    path = f"/api/v2/knowledge/reference/releases/{sequence}/read/{key}/{version}?purpose=EXPLORATION"
    try:
        detail = json.loads(fetch(path, "application/json", release_check.MAX_ASSET_BYTES))
    except HTTPError as error:
        with error:
            if error.code in (403, 404):
                return error.code
            raise ValueError(f"回读预期证据 {reference} 发生 HTTP {error.code}") from error
    receipt = detail.get("reference") if isinstance(detail, dict) else None
    if (not isinstance(receipt, dict) or type(receipt.get("sequence")) is not int or receipt["sequence"] != sequence
            or receipt.get("knowledgeId") != key or type(receipt.get("version")) is not int
            or receipt["version"] != int(version) or detail.get("purpose") != "EXPLORATION"):
        raise ValueError(f"回读预期证据 {reference} 的发行、精确版本或用途不符")
    return 200


def readable_ranks(ranks, read_status):
    return {reference: rank if read_status[reference] == 200 else None for reference, rank in ranks.items()}


def count_hits(rows, limit):
    return sum(any(rank is not None and rank <= limit for rank in row["ranks"].values()) for row in rows)


def macro_recall(rows, limit):
    """按题平均同一评测口径内找到的证据比例，缺证题无召回率分母。"""
    ratios = [sum(rank is not None and rank <= limit for rank in row["ranks"].values()) / len(row["ranks"])
              for row in rows if row["ranks"]]
    return round(sum(ratios) / len(ratios), 6) if ratios else None


def relevance(fetch, path):
    return score_cases(fetch, *load_cases(path))


def score_cases(fetch, cases, digest, diagnostic_depth=None, *, verify_evidence=False):
    rows = []
    policies = {}
    for case in cases:
        query = {"q": case["question"]}
        sequence = case["release"]
        first = read_page(fetch, sequence, query)
        if policies.setdefault(sequence, first.policy_epoch) != first.policy_epoch:
            raise ValueError(f"发行 {sequence} 的评测策略发生变化，请在固定快照上重跑")
        references = first.references
        ranks = evidence_ranks(case["evidence"], references)
        row = {"id": case["id"], "category": case.get("category", "frozen"),
               "firstFour": references[:4], "ranks": ranks}
        if verify_evidence:
            read_status = {ref: evidence_read_status(fetch, case["release"], ref) for ref in ranks}
            row.update(searchCandidateRanks=ranks, evidenceReadHttp=read_status, ranks=readable_ranks(ranks, read_status))
        if diagnostic_depth is not None:
            try:
                scanned = diagnostic_references(fetch, case["release"], query, first, diagnostic_depth)
            except (HTTPError, ValueError) as invalid:
                if isinstance(invalid, HTTPError):
                    invalid.close()
                raise ValueError(f"题目 {case['id']} 的授权分页诊断失效，请复验同一候选") from invalid
            scanned_ranks = evidence_ranks(case["evidence"], scanned)
            row["diagnostic"] = {"scanned": len(scanned), "authorizedTotal": first.total,
                                 "policyEpoch": first.policy_epoch, "ranks": scanned_ranks}
            if verify_evidence:
                row["diagnostic"].update(searchCandidateRanks=scanned_ranks,
                                         ranks=readable_ranks(scanned_ranks, read_status))
        rows.append(row)
    by_category = {}
    for category in sorted({row["category"] for row in rows}):
        items = [row for row in rows if row["category"] == category]
        by_category[category] = {"cases": len(items), "hitAt4": count_hits(items, 4), "hitAt20": count_hits(items, 20)}
    report = {"corpusSha256": digest, "cases": len(rows), "hitAt4": count_hits(rows, 4),
              "hitAt20": count_hits(rows, 20), "macroRecallAt4": macro_recall(rows, 4),
              "macroRecallAt20": macro_recall(rows, 20), "policyEpochByRelease": policies,
              "categories": by_category, "queries": rows}
    if verify_evidence:
        report["evidenceVerification"] = "EXACT_DETAIL_SAME_READER"
    if diagnostic_depth is not None:
        report["diagnosticDepth"] = diagnostic_depth
        report["hitAtDiagnosticDepth"] = count_hits([row["diagnostic"] for row in rows], diagnostic_depth)
    return report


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
    parser.add_argument("--diagnostic-depth", type=int,
                        help="针对封存题沿同一授权选集最多检查 500 条，前四和前二十门槛照常")
    parser.add_argument("--latency-only", action="store_true", help="复用冻结题回执，只测指定发行的尾延迟")
    parser.add_argument("--min-hit-at-four", action="append", default=[], type=quality_floor,
                        metavar="CORPUS=HITS", help="按已有参考门槛核验指定冻结题集，可重复使用")
    parser.add_argument("--max-keyword-p95-ms", type=int, help="全文和全文筛选的已登记 P95 延迟门槛")
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    if not (0 < len(args.release) <= 4 and len(args.workers) <= 4 and 1 <= args.rounds <= 250
            and all(sequence > 0 for sequence in args.release) and all(1 <= workers <= 32 for workers in args.workers)):
        parser.error("需要 1 至 4 个发行、最多 4 档并发、每档 1 至 32 个客户端及 1 至 250 轮")
    if args.diagnostic_depth is not None and (
            not args.independent_corpus or not PAGE_SIZE < args.diagnostic_depth <= MAX_DIAGNOSTIC_DEPTH):
        parser.error("诊断深度需使用独立题集，且为 21 至 500 条")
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
        try:
            report["quality"] = {"independent": score_cases(fetch, *frozen, diagnostic_depth=args.diagnostic_depth,
                                                            verify_evidence=True)}
        except ValueError as invalid:
            parser.error(str(invalid))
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
