"""Measure the same running V2 topology over a resource acceptance window."""

import argparse
import json
import re
import subprocess
import time
from datetime import datetime, timezone
from pathlib import Path


APPLICATIONS = {"gateway", "catalog", "search", "authority", "graph", "resource",
                "assistant", "planning", "production", "projection-reconciliation", "web"}
DEPENDENCIES = {"mysql", "redis", "elasticsearch", "neo4j", "rocketmq", "nacos",
                "keycloak", "minio", "xxl-job", "otel", "loki", "tempo", "prometheus", "grafana"}
UNITS = {"B": 1, "kB": 1000, "KiB": 1024, "MB": 1000 ** 2, "MiB": 1024 ** 2,
         "GB": 1000 ** 3, "GiB": 1024 ** 3, "TB": 1000 ** 4, "TiB": 1024 ** 4}


def docker(*args):
    return subprocess.check_output(["docker", *args], text=True, timeout=20).strip()


def bytes_from(docker_size):
    match = re.fullmatch(r"([0-9]+(?:\.[0-9]+)?)\s*([a-zA-Z]+)", docker_size.strip())
    if match is None:
        raise ValueError(f"Docker 内存格式无效：{docker_size}")
    value, unit = match.groups()
    return round(float(value) * UNITS[unit])


def read_topology(path):
    topology = json.loads(path.read_text())
    if not isinstance(topology, dict):
        raise ValueError("拓扑须为角色到容器列表的 JSON 对象")
    missing = (APPLICATIONS | DEPENDENCIES) - topology.keys()
    if missing:
        raise ValueError("拓扑缺少 " + "、".join(sorted(missing)))
    roles = {}
    for role, names in topology.items():
        if not isinstance(names, list) or not names or not all(isinstance(name, str) and name for name in names):
            raise ValueError(f"{role} 需要至少一个容器名")
        found = docker("inspect", "--type", "container", "--format", "{{.Id}}", "--", *names).splitlines()
        if len(set(found)) != len(names):
            raise ValueError(f"{role} 容器清单不完整")
        for identity in found:
            roles.setdefault(identity, []).append(role)
    return roles


def state(identities):
    template = ('{"id":{{json .Id}},"image":{{json .Image}},"running":{{.State.Running}},'
                '"oomKilled":{{.State.OOMKilled}},"restartCount":{{.RestartCount}},'
                '"startedAt":{{json .State.StartedAt}},"memoryLimitBytes":{{.HostConfig.Memory}}}')
    rows = [json.loads(line) for line in docker("inspect", "--format", template, *identities).splitlines()]
    if len(rows) != len(identities) or any(not row["running"] or row["oomKilled"] for row in rows):
        raise ValueError("采样要求同一候选的全部容器处于运行状态且无 OOM 记录")
    return {row.pop("id"): row for row in rows}


def usage(identities):
    result = {}
    for line in docker("stats", "--no-stream", "--no-trunc", "--format", "{{json .}}", *identities).splitlines():
        row = json.loads(line)
        used, _ = row["MemUsage"].split(" / ", 1)
        result[row["ID"]] = {"workingSetBytes": bytes_from(used), "cpuPercent": float(row["CPUPerc"].rstrip("%")),
                             "pids": int(row["PIDs"])}
    if result.keys() != identities.keys():
        raise ValueError("采样时有容器缺失，无法计算全拓扑资源占用")
    return result


def record(stream, value):
    stream.write(json.dumps(value, ensure_ascii=False) + "\n")
    stream.flush()


def sample(stream, topology, duration, interval):
    initial = state(topology)
    capacity, cpus = map(int, docker("info", "--format", "{{.MemTotal}} {{.NCPU}}").split())
    start = time.monotonic()
    ordinal = peak = 0
    record(stream, {"event": "start", "at": datetime.now(timezone.utc).isoformat(),
                    "dockerCapacityBytes": capacity, "dockerCpus": cpus,
                    "containers": {key: {"roles": roles, **initial[key]} for key, roles in topology.items()}})
    while True:
        metrics = usage(topology)
        if state(topology) != initial:
            raise ValueError("采样期间出现容器重启、替换、OOM 或配额变化")
        total = sum(row["workingSetBytes"] for row in metrics.values())
        peak = max(peak, total)
        elapsed = time.monotonic() - start
        ordinal += 1
        record(stream, {"event": "sample", "elapsedSeconds": round(elapsed, 2),
                        "workingSetBytes": total, "containers": metrics})
        if elapsed >= duration:
            break
        time.sleep(min(interval, duration - elapsed))
    record(stream, {"event": "complete", "samples": ordinal, "elapsedSeconds": round(elapsed, 2),
                    "peakSampledWorkingSetBytes": peak})


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--topology", type=Path, required=True, help="角色到容器名列表的 JSON 对象")
    parser.add_argument("--output", type=Path, required=True, help="新建 JSONL 回执，结束行标识采样完成")
    parser.add_argument("--duration-seconds", type=int, default=7200, choices=range(1, 28801), metavar="1–28800")
    parser.add_argument("--interval-seconds", type=int, default=15, choices=range(1, 61), metavar="1–60")
    args = parser.parse_args()
    try:
        topology = read_topology(args.topology)
        with args.output.open("x") as stream:
            sample(stream, topology, args.duration_seconds, args.interval_seconds)
    except (OSError, ValueError, KeyError, subprocess.SubprocessError) as failure:
        parser.exit(1, str(failure) + "\n")


if __name__ == "__main__":
    main()
