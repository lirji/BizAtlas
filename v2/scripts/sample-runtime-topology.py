"""Preflight an isolated V2 resource window or measure its running topology."""

import argparse
import ipaddress
import json
import re
import subprocess
import sys
import time
from datetime import datetime, timezone
from pathlib import Path


APPLICATIONS = {
    "gateway": {"gateway"},
    "catalog": {"catalog", "catalog-replica", "catalog-service"},
    "search": {"search", "search-service"},
    "authority": {"authority", "authority-replica", "knowledge-authority"},
    "graph": {"graph", "graph-projection"},
    "resource": {"resource", "resource-projection"},
    "assistant": {"assistant", "assistant-service"},
    "planning": {"planning", "planning-service"},
    "production": {"production", "production-service"},
    "projection-reconciliation": {"projection-reconciliation"},
    "web": {"web"},
}
MIB = 1024 ** 2
OBSERVABILITY = {"otel", "loki", "tempo", "prometheus", "grafana"}
DEPENDENCIES = {"mysql", "redis", "elasticsearch", "neo4j", "rocketmq", "nacos",
                "keycloak", "minio", "xxl-job"} | OBSERVABILITY
REQUIRED_ROLES = APPLICATIONS.keys() | DEPENDENCIES
REQUIRED_BY_SCOPE = {"enterprise": REQUIRED_ROLES, "local": REQUIRED_ROLES - OBSERVABILITY}
COMPONENT_ROLES = {"otel-collector": "otel", "metrics-bridge": "otel",
                   "rocketmq-broker": "rocketmq", "rocketmq-nameserver": "rocketmq",
                   "xxl-job-admin": "xxl-job"}
SERVICE_ROLES = {name: role for role, names in APPLICATIONS.items() for name in names} | COMPONENT_ROLES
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


def read_topology(path, *, scope="enterprise"):
    topology = json.loads(path.read_text())
    if not isinstance(topology, dict):
        raise ValueError("拓扑须为角色到容器列表的 JSON 对象")
    missing = REQUIRED_BY_SCOPE[scope] - topology.keys()
    if missing:
        raise ValueError("拓扑缺少 " + "、".join(sorted(missing)))
    if scope == "local" and (not isinstance(topology["rocketmq"], list) or len(topology["rocketmq"]) != 2 or
                             (topology.keys() & OBSERVABILITY) not in (set(), OBSERVABILITY)):
        raise ValueError("本机拓扑须登记两个 RocketMQ 容器，观测组须完整启停")
    roles = {}
    for role, names in topology.items():
        if not isinstance(names, list) or not names or not all(isinstance(name, str) and name for name in names):
            raise ValueError(f"{role} 需要至少一个容器名")
        found = docker("inspect", "--type", "container", "--format", "{{.Id}}", "--", *names).splitlines()
        if len(set(found)) != len(names):
            raise ValueError(f"{role} 容器清单不完整")
        for identity in found:
            roles.setdefault(identity, []).append(role)
    for identity, names in roles.items():
        if len(names) > 1 and (scope == "local" or APPLICATIONS.keys() & set(names)):
            raise ValueError(f"应用必须单独登记：{identity} 被用于 " + "、".join(names))
    return roles


def private_compose_resource(resource, project):
    return resource and not resource.get("external") and resource.get("name", "").startswith(project + "_")


def compose_plan(source, *, scope="enterprise"):
    """从展开后的 Compose JSON 计算候选全量限额，不保存环境配置。"""
    spec = json.load(source)
    if not isinstance(spec, dict) or not isinstance(spec.get("services"), dict) or not spec.get("name"):
        raise ValueError("需要 docker compose config --format json 的规范输出")
    project = spec["name"]
    networks = spec.get("networks") or {}
    volumes = spec.get("volumes") or {}
    services = {}
    violations = []
    for name, service in spec["services"].items():
        deploy = service.get("deploy") or {}
        replicas = int(service.get("scale", deploy.get("replicas", 1)))
        if replicas < 0:
            raise ValueError(f"{name} 副本数无效")
        if replicas == 0:
            continue
        limit = int(service.get("mem_limit") or ((deploy.get("resources") or {}).get("limits") or {}).get("memory") or 0)
        services[name] = {"role": SERVICE_ROLES.get(name, name), "replicas": replicas, "memoryLimitBytes": limit}
        if limit <= 0:
            violations.append({"check": "composeMemoryLimit", "service": name})
        mode = service.get("network_mode", "")
        if mode or not service.get("networks"):
            violations.append({"check": "composeNetworkMode", "service": name})
        for network in service.get("networks") or []:
            if not private_compose_resource(networks.get(network), project):
                violations.append({"check": "composeNetwork", "service": name, "network": network})
        if service.get("privileged"):
            violations.append({"check": "composePrivileged", "service": name})
        for port in service.get("ports") or []:
            if not loopback(port.get("host_ip", "")):
                violations.append({"check": "composePublicPort", "service": name, "target": port["target"]})
        for mount in service.get("volumes") or []:
            if mount["type"] == "volume" and mount.get("source") \
                    and not private_compose_resource(volumes.get(mount["source"]), project):
                violations.append({"check": "composeVolume", "service": name, "target": mount["target"]})
            if mount["type"] == "bind" and not mount.get("read_only"):
                violations.append({"check": "composeWritableBind", "service": name, "target": mount["target"]})
    missing = REQUIRED_BY_SCOPE[scope] - {service["role"] for service in services.values()}
    if missing:
        violations.append({"check": "composeMissingRoles", "roles": sorted(missing)})
    planned = {"project": project, "services": services}
    candidate = sum(service["memoryLimitBytes"] * service["replicas"] for service in services.values())
    return planned, candidate, violations


def state(identities):
    template = ('{"id":{{json .Id}},"image":{{json .Image}},"running":{{.State.Running}},'
                '"oomKilled":{{.State.OOMKilled}},"restartCount":{{.RestartCount}},'
                '"startedAt":{{json .State.StartedAt}},"memoryLimitBytes":{{.HostConfig.Memory}},'
                '"nanoCpus":{{.HostConfig.NanoCpus}},"cpuQuota":{{.HostConfig.CpuQuota}},'
                '"cpuPeriod":{{.HostConfig.CpuPeriod}},"cpusetCpus":{{json .HostConfig.CpusetCpus}}}')
    rows = [json.loads(line) for line in docker("inspect", "--format", template, *identities).splitlines()]
    if len(rows) != len(identities) or any(not row["running"] or row["oomKilled"] for row in rows):
        raise ValueError("采样要求同一候选的全部容器处于运行状态且无 OOM 记录")
    return {row.pop("id"): row for row in rows}


def usage(identities):
    if not identities:
        return {}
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


def capacity():
    memory, cpus = map(int, docker("info", "--format", "{{.MemTotal}} {{.NCPU}}").split())
    if memory <= 0 or cpus <= 0:
        raise ValueError("Docker 未返回可用的内存及 CPU 容量")
    return memory, cpus


def loopback(address):
    try:
        return ipaddress.ip_address(address).is_loopback
    except ValueError:
        return False


def isolation_violations(topology, projects, *, scope="enterprise"):
    template = ('{"id":{{json .Id}},"project":{{json (index .Config.Labels "com.docker.compose.project")}},'
                '"service":{{json (index .Config.Labels "com.docker.compose.service")}},'
                '"mode":{{json .HostConfig.NetworkMode}},"networks":{{json .NetworkSettings.Networks}},'
                '"ports":{{json .NetworkSettings.Ports}},"privileged":{{.HostConfig.Privileged}}}')
    containers = [json.loads(line) for line in docker("inspect", "--format", template, *topology).splitlines()]
    if {row["id"] for row in containers} != topology.keys():
        raise ValueError("无法核对所有候选容器的身份和网络")
    violations = []
    network_ids = set()
    rocketmq_services = set()
    for row in containers:
        if row["project"] not in projects:
            violations.append({"check": "containerProject", "containerId": row["id"], "project": row["project"]})
        for role in topology[row["id"]]:
            service = row["service"]
            wrong_application = role in APPLICATIONS and service not in APPLICATIONS[role]
            wrong_component = scope == "local" and SERVICE_ROLES.get(service, service) != role
            if wrong_application or wrong_component:
                violations.append({"check": "containerService", "containerId": row["id"],
                                   "role": role, "service": service})
            if role == "rocketmq":
                rocketmq_services.add(service)
        if row["privileged"]:
            violations.append({"check": "containerPrivileged", "containerId": row["id"]})
        for port, bindings in (row["ports"] or {}).items():
            if any(not loopback(binding["HostIp"]) for binding in bindings or []):
                violations.append({"check": "containerPublicPort", "containerId": row["id"], "port": port})
        if row["mode"] == "host" or row["mode"].startswith("container:") or not row["networks"]:
            violations.append({"check": "containerNetworkMode", "containerId": row["id"], "mode": row["mode"]})
        network_ids.update(network["NetworkID"] for network in (row["networks"] or {}).values())
    if scope == "local" and rocketmq_services != {"rocketmq", "rocketmq-nameserver"}:
        violations.append({"check": "rocketmqServices", "actual": sorted(rocketmq_services)})
    if not network_ids:
        return violations
    template = ('{"id":{{json .Id}},"project":{{json (index .Labels "com.docker.compose.project")}},'
                '"containers":{{json .Containers}}}')
    networks = [json.loads(line) for line in
                docker("network", "inspect", "--format", template, *sorted(network_ids)).splitlines()]
    if {row["id"] for row in networks} != network_ids:
        raise ValueError("无法核对所有候选网络的实际成员")
    for row in networks:
        outside = sorted(set(row["containers"] or {}) - topology.keys())
        if row["project"] not in projects or outside:
            violations.append({"check": "isolatedNetwork", "networkId": row["id"], "project": row["project"],
                               "outsideContainerIds": outside})
    return violations


def preflight(stream, topology, projects, planned_memory, reserve, minimum_cpus, plan=None, *, scope="enterprise"):
    docker_memory, docker_cpus = capacity()
    running = dict.fromkeys(docker("ps", "-q", "--no-trunc").splitlines())
    if not topology.keys() <= running.keys():
        raise ValueError("存在未运行的候选容器")
    initial = state(topology) if topology else {}
    violations = isolation_violations(topology, projects, scope=scope) if topology else []
    if any(row["memoryLimitBytes"] <= 0 for row in initial.values()):
        violations.append({"check": "containerMemoryLimit",
                           "containerIds": sorted(key for key, row in initial.items() if row["memoryLimitBytes"] <= 0)})
    working_set = usage(running)
    if set(docker("ps", "-q", "--no-trunc").splitlines()) != running.keys() or (topology and state(topology) != initial):
        raise ValueError("预检期间运行容器或候选配置变化，请重新采样")
    # 候选按硬上限预算；其他常驻容器仍占内存，同一候选不与当前工作集重复相加。
    other = sum(row["workingSetBytes"] for key, row in working_set.items() if key not in topology)
    candidate = sum(row["memoryLimitBytes"] for row in initial.values()) if topology else planned_memory
    required = other + candidate + reserve
    if required > docker_memory:
        violations.append({"check": "dockerMemory", "shortfallBytes": required - docker_memory})
    if docker_cpus < minimum_cpus:
        violations.append({"check": "dockerCpus", "available": docker_cpus, "minimum": minimum_cpus})
    record(stream, {"event": "preflight", "at": datetime.now(timezone.utc).isoformat(),
                    "scope": "compose-plan" if plan else "running-topology" if topology else "planned-budget",
                    "passed": not violations, **(plan or {}),
                    "dockerCapacityBytes": docker_memory, "dockerCpus": docker_cpus,
                    "runningContainers": len(running), "otherWorkingSetBytes": other,
                    "candidateMemoryLimitBytes": candidate, "reserveBytes": reserve, "requiredBytes": required,
                    "containers": initial, "violations": violations})
    return not violations

def sample(stream, topology, duration, interval, projects=(), *, scope="enterprise"):
    initial = state(topology)
    docker_memory, cpus = capacity()
    start = time.monotonic()
    ordinal = peak = 0
    record(stream, {"event": "start", "at": datetime.now(timezone.utc).isoformat(),
                    "dockerCapacityBytes": docker_memory, "dockerCpus": cpus,
                    "durationSeconds": duration, "intervalSeconds": interval,
                    "isolatedProjects": sorted(projects), "profile": scope,
                    "containers": {key: {"roles": roles, **initial[key]} for key, roles in topology.items()}})
    while True:
        metrics = usage(topology)
        if state(topology) != initial:
            raise ValueError("采样期间出现容器重启、替换、OOM 或配额变化")
        if projects:
            violations = isolation_violations(topology, projects, scope=scope)
            if violations or any(row["memoryLimitBytes"] <= 0 for row in initial.values()):
                record(stream, {"event": "rejected", "violations": violations,
                                "hardMemoryLimits": all(row["memoryLimitBytes"] > 0 for row in initial.values())})
                raise ValueError("候选隔离或内存限额不满足采样要求")
        total = sum(row["workingSetBytes"] for row in metrics.values())
        peak = max(peak, total)
        elapsed = time.monotonic() - start
        ordinal += 1
        record(stream, {"event": "sample", "elapsedSeconds": round(elapsed, 2),
                        "workingSetBytes": total, "containers": metrics})
        if elapsed >= duration:
            break
        # 将读取 Docker 指标的耗时计入采样间隔，避免探针逐轮推迟。
        time.sleep(max(0, min(ordinal * interval, duration) - elapsed))
    record(stream, {"event": "complete", "samples": ordinal, "elapsedSeconds": round(elapsed, 2), "profile": scope,
                    "isolationVerified": bool(projects), "peakSampledWorkingSetBytes": peak})


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--topology", type=Path, help="角色到容器名列表的 JSON 对象")
    parser.add_argument("--scope", choices=REQUIRED_BY_SCOPE, default="enterprise",
                        help="按目标验收范围验证必需角色")
    parser.add_argument("--output", type=Path, required=True, help="新建 JSONL 预检或采样回执")
    parser.add_argument("--duration-seconds", type=int, default=7200, choices=range(1, 28801), metavar="1–28800")
    parser.add_argument("--interval-seconds", type=int, default=15, choices=range(1, 61), metavar="1–60")
    parser.add_argument("--preflight", action="store_true", help="只读检查资源余量，指定拓扑时同时检查容器隔离")
    parser.add_argument("--planned-memory-mib", type=int, help="启动前预检使用的整套候选内存上限总和")
    parser.add_argument("--compose-plan", help="从 Compose 规范 JSON 验证全量拓扑及限额，- 读取标准输入")
    parser.add_argument("--reserve-mib", type=int, help="预检保留的 Docker 内存，覆盖估算外的开销")
    parser.add_argument("--minimum-cpus", type=int, help="预检所需的最小 Docker CPU 数")
    parser.add_argument("--isolated-project", action="append", default=[], help="预检或长时采样允许的隔离 Compose 项目，可重复指定")
    args = parser.parse_args()
    values = (args.planned_memory_mib, args.reserve_mib, args.minimum_cpus)
    if any(value is not None and value <= 0 for value in values):
        parser.error("内存和 CPU 参数须为正整数")
    if args.preflight:
        sources = (args.topology, args.planned_memory_mib, args.compose_plan)
        if not args.reserve_mib or sum(bool(source) for source in sources) != 1:
            parser.error("预检须指定保留内存，并选择运行拓扑、计划内存或 Compose 规范")
        if bool(args.topology) != bool(args.isolated_project):
            parser.error("运行拓扑预检须同时登记隔离 Compose 项目")
    elif args.topology is None or args.compose_plan is not None or any(value is not None for value in values):
        parser.error("采样须指定运行拓扑，预算参数用于预检")
    errors = (OSError, ValueError, KeyError, TypeError, subprocess.SubprocessError)
    try:
        if args.preflight:
            with args.output.open("x") as stream:
                try:
                    topology = read_topology(args.topology, scope=args.scope) if args.topology else {}
                    planned_memory = (args.planned_memory_mib or 0) * MIB
                    plan = None
                    if args.compose_plan:
                        if args.compose_plan == "-":
                            plan, planned_memory, violations = compose_plan(sys.stdin, scope=args.scope)
                        else:
                            with Path(args.compose_plan).open() as source:
                                plan, planned_memory, violations = compose_plan(source, scope=args.scope)
                        if violations:
                            record(stream, {"event": "preflight", "at": datetime.now(timezone.utc).isoformat(),
                                            "scope": "compose-plan", "passed": False, **plan,
                                            "candidateMemoryLimitBytes": planned_memory, "violations": violations})
                            return 1
                    passed = preflight(stream, topology, set(args.isolated_project), planned_memory,
                                       args.reserve_mib * MIB, args.minimum_cpus or 1, plan, scope=args.scope)
                except errors as failure:
                    record(stream, {"event": "preflight", "passed": False, "error": str(failure)})
                    raise
            return 0 if passed else 1
        topology = read_topology(args.topology, scope=args.scope)
        with args.output.open("x") as stream:
            sample(stream, topology, args.duration_seconds, args.interval_seconds, set(args.isolated_project), scope=args.scope)
    except errors as failure:
        parser.exit(1, str(failure) + "\n")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
