"""离线复算 R83 分组容量回执。只输出聚合指标，不签发全拓扑验收结论。"""

import argparse
from collections import Counter, defaultdict
import json
import math
import re
from pathlib import Path


# (读者数，每秒计划读取，秒数)。SSE 独立每四秒一次，授权检查不计读取吞吐。
PHASES = {"pilot": (4, 8, 32), "steady": (4, 8, 1800), "peak": (8, 16, 60), "recovery": (4, 8, 60)}
SSE_CLIENT = 11
ROUTES = ("browse", "head", "focused", "graph", "broad", "head", "filtered", "graph",
          "hot", "head", "hot", "graph", "hot", "head", "hot", "head")
KEYWORDS = {"focused", "broad", "filtered"} | {f"hot{i}" for i in range(8)}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def number(value):
    return type(value) in (int, float) and math.isfinite(value) and value >= 0


def rows(path):
    with path.open(encoding="utf-8") as stream:
        for line in stream:
            yield json.loads(line)


def expected_route(client, slot):
    if client == SSE_CLIENT:
        return "sse"
    index = (slot + client * 5) % len(ROUTES)
    route = ROUTES[index]
    if route == "hot":
        ordinal = (slot // len(ROUTES)) * 4 + client + (index - 8) // 2
        return f"hot{ordinal % 8}"
    return route


def metrics(times):
    """成功请求按近秩统计。失败数和未发出的时隙另外保留。"""
    ordered = sorted(times)
    return {f"p{p}": ordered[math.ceil(p * len(ordered) / 100) - 1] for p in (50, 95, 99)} if ordered else {}


def phase_report(phase, samples):
    name = phase["name"]
    clients, rate, duration = PHASES[name]
    seconds = phase["seconds"]
    require(phase["clients"] == clients and phase["rate"] == rate and number(seconds) and seconds >= duration,
            "阶段时长、并发或计划速率不符")
    require(number(phase["wall"]) and abs(phase["wall"] - seconds) < 1, "墙钟与计时不一致，检查休眠或中断")
    seen = set()
    sent = Counter()
    failures = Counter()
    times = defaultdict(list)
    for sample in samples:
        client, slot = sample["client"], sample["slot"]
        require(type(client) is int and (0 <= client < clients or client == SSE_CLIENT), "主体不在本阶段计划内")
        slots = duration // 4 if client == SSE_CLIENT else duration * rate // clients
        require(type(slot) is int and 0 <= slot < slots and (client, slot) not in seen, "重复或越界时隙")
        seen.add((client, slot))
        route = expected_route(client, slot)
        require(sample["phase"] == name and sample["route"] == route, "请求与计划路由不符")
        ms, at = sample["ms"], sample["at"]
        require(number(ms) and number(at) and at + ms / 1000 <= seconds + .002, "无效请求时长")
        require(isinstance(sample["error"], str), "错误字段缺失")
        sent[route] += 1
        if sample["error"]:
            failures[sample["error"]] += 1
        else:
            times[route].append(ms)
    require(len(seen) == phase["count"] and dict(failures) == phase["errors"], "明细与阶段计数不一致")
    read_count = len(seen) - sent["sse"]
    missed = duration * rate - read_count
    require(missed == phase["lost"] and duration // 4 - sent["sse"] == phase["sseLost"], "漏发时隙统计不一致")
    successes = sum(len(values) for route, values in times.items() if route != "sse")
    routes = {route: {"sent": count, "failed": count - len(times[route]), "ms": metrics(times[route])}
              for route, count in sorted(sent.items())}
    slow = sorted(k for k in KEYWORDS if routes.get(k, {}).get("ms", {}).get("p95", math.inf) >= 600)
    return {"seconds": seconds, "reads": read_count, "readRps": round(successes / seconds, 5),
            "missedReads": missed, "missedSse": phase["sseLost"], "failures": sum(failures.values()),
            "missingOrSlowKeywords": slow, "routes": routes}


def cache_delta(folder, phase):
    def snapshot(point):
        data = {}
        for line in (folder / f"authority.{phase}{point}.snapshot").read_text().splitlines():
            key, count, _ = line.split()
            data[key] = float(count)
        return data

    before, after = snapshot("before"), snapshot("after")
    result = {}
    for key in ("cache.gets.hit", "cache.gets.miss", "cache.recent.hit", "membership", "facets", "summaries"):
        diff = after[key] - before[key]
        require(number(diff) and diff.is_integer(), "计数器重置或无效")
        result[key] = int(diff)
    # 备用位置命中已在主缓存计过一次 miss，不能再次增加分母。并发合并和拒绝也会影响实际加载数。
    hits, misses = result["cache.gets.hit"], result["cache.gets.miss"]
    recent = result["cache.recent.hit"]
    require(recent <= misses and hits + misses > 0, "缺少可用的缓存观测")
    result["reuseFraction"] = round((hits + recent) / (hits + misses), 5)
    return result


def inventory(folder, run):
    """增长档需同时有独立样本、投影校验和网关读回，不能仅凭启动参数认定规模。"""
    seeded = json.loads((folder / "es-index.json").read_bytes())
    require(seeded["count"] == 2407 and run["release"] == 83 and run["policyEpoch"] == 83, "基线不匹配")
    if run["scale"] == "base":
        require(not (folder / "growth.json").exists(), "真实组混入构拟回执")
        return {"items": 2407, "synthetic": 0}
    require(run["scale"] == "growth", "未知数据档")
    growth = json.loads((folder / "growth.json").read_bytes())
    check = json.loads((folder / "growth-readback.json").read_bytes())
    require(growth["runId"] == run["runId"] and growth["sourceSqlSha256"] == run["sourceSqlSha256"]
            and growth["release"] == 83 and growth["policyEpoch"] == 83, "增长回执不属于当前窗口")
    before, after = growth["before"], growth["after"]
    require(before["released"] == 2407 and after["released"] == check["browseTotal"] == 3611
            and after["workspaceVersions"] - before["workspaceVersions"] == 2408
            and after["fixtureHistorical"] == growth["syntheticItems"] == 1204
            and 0 < check["fixtureMatches"] <= min(20, check["matchTotal"])
            and growth["documentDigest"] != seeded["documentDigest"], "增长投影、历史版本或网关回读不符")
    return {"items": 3611, "synthetic": 1204, "syntheticHistorical": 1204}


def resources(folder, run):
    """样本仅反映采样时刻的 MySQL 容器；不据此推断全拓扑峰值。"""
    cleanup = json.loads((folder / "mysql-cleanup.json").read_bytes())
    require(cleanup["runId"] == run["runId"] and cleanup["containerId"] == run["mysqlContainer"]
            and cleanup["remainingContainers"] == 0 and cleanup["anonymousVolumeAbsent"] is True,
            "隔离容器及匿名卷回收未确认")
    observed, errors = [], 0
    for row in rows(folder / "resource.jsonl"):
        if "error" in row:
            errors += 1
            continue
        usage = re.fullmatch(r"([0-9.]+)MiB / 900MiB [0-9.]+%", row["mysql"])
        require(usage and number(row["at"]), "未知资源样本")
        observed.append((row["at"], float(usage[1]), row["state"]))
    require(len(observed) >= 2, "资源样本不足")
    gaps = [b[0] - a[0] for a, b in zip(observed, observed[1:])]
    require(min(gaps) > 0, "资源时钟倒退")
    return {"samples": len(observed), "sampleErrors": errors, "sampleSpanSeconds": observed[-1][0] - observed[0][0],
            "maxGapSeconds": max(gaps), "mysqlPeakMiB": max(used for _, used, _ in observed),
            "restartOrOomObserved": any(state != "0 false" for _, _, state in observed)}


def summarize(folder):
    run = json.loads((folder / "runtime.json").read_bytes())
    scale = inventory(folder, run)
    phases = list(rows(folder / "phases.jsonl"))
    require([p["name"] for p in phases] == list(PHASES), "阶段缺失、重复或顺序错误")
    by_phase = defaultdict(list)
    for row in rows(folder / "requests.jsonl"):
        require(row["phase"] in PHASES, "未知请求阶段")
        by_phase[row["phase"]].append(row)
    summary = {}
    for phase in phases:
        name = phase["name"]
        summary[name] = phase_report(phase, by_phase[name])
        summary[name]["authority"] = cache_delta(folder, name)
    changes = list(rows(folder / "policy.jsonl"))
    require(len(changes) == 5 and all(number(c["at"]) and abs(c["at"] - i * 300) < 1
            and c["epoch"] == 85 + 2 * i and number(c["seconds"]) for i, c in enumerate(changes, 1)),
            "周期授权变更缺失或策略修订不连续")
    return {"scope": "r83-grouped", "runId": run["runId"], "scale": run["scale"],
            "inventory": scale, "resources": resources(folder, run),
            "periodicReaderChanges": len(changes), "phases": summary}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("folder", type=Path)
    print(json.dumps(summarize(parser.parse_args().folder), ensure_ascii=False, indent=2))
