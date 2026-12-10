"""Start, check, and stop the built BizAtlas V2 loopback services."""

import argparse
import fcntl
import json
import os
import secrets
import signal
import socket
import subprocess
import sys
import time
from dataclasses import dataclass
from pathlib import Path
from urllib.error import URLError
from urllib.request import ProxyHandler, build_opener

ROOT = Path(__file__).resolve().parents[2]
RUNTIME = ROOT / ".runtime" / "bizatlas-v2" / "local"
LOOPBACK_HTTP = build_opener(ProxyHandler({}))
GRACEFUL_STOP_SECONDS = 30


@dataclass(frozen=True)
class Service:
    name: str
    module: str
    artifact: str
    port: int
    arguments: tuple = ()

    @property
    def jar(self):
        return ROOT / "v2" / self.module / "target" / f"{self.artifact}-2.0.0-SNAPSHOT.jar"

    @property
    def port_env(self):
        return "BIZATLAS_V2_" + self.name.upper() + "_PORT"


CATALOG = Service("catalog", "catalog-service", "catalog-service", 18812)
SEARCH = Service("search", "search-service", "search-service", 18813)
GATEWAY = Service("gateway", "gateway", "bizatlas-gateway", 18811)
AUTHORITY = Service("authority", "knowledge-authority", "knowledge-authority", 18814,
                    ("--bizatlas.authority.governance.enabled=false",))
GRAPH = Service("graph", "graph-projection", "graph-projection", 18818, ("serve",))
RESOURCE = Service("resource", "resource-projection", "resource-projection", 18820, ("serve",))
ASSISTANT = Service("assistant", "assistant-service", "assistant-service", 18825, ("serve",))
PLANNING = Service("planning", "planning-service", "planning-service", 18822)
PRODUCTION = Service("production", "production-service", "production-service", 18824)
REFERENCE_SERVICES = (CATALOG, AUTHORITY, SEARCH, GRAPH, RESOURCE)
PROFILES = {
    "foundation": (CATALOG, SEARCH, GATEWAY),
    "reference": (*REFERENCE_SERVICES, GATEWAY),
    "assistant": (*REFERENCE_SERVICES, ASSISTANT, GATEWAY),
    "full-read": (*REFERENCE_SERVICES, PLANNING, PRODUCTION, ASSISTANT, GATEWAY),
}


def pid_matches(service):
    status = subprocess.run(["ps", "-ww", "-p", str(service["pid"]), "-o", "command="],
                            capture_output=True, text=True, check=False)
    return status.returncode == 0 and service["marker"] in status.stdout and ("-jar " + service["jar"]) in status.stdout


def ready(port):
    try:
        with LOOPBACK_HTTP.open(f"http://127.0.0.1:{port}/actuator/health/readiness", timeout=1) as response:
            return response.status == 200 and json.loads(response.read(8192)).get("status") == "UP"
    except (URLError, OSError, ValueError):
        return False


def writing_state(state_file, entries):
    temporary = state_file.with_suffix(".tmp")
    temporary.write_text(json.dumps(entries, indent=2) + "\n")
    temporary.replace(state_file)


def stop(entries):
    active = [entry for entry in reversed(entries) if pid_matches(entry)]
    for entry in active:
        try:
            os.kill(entry["pid"], signal.SIGTERM)
        except ProcessLookupError:
            continue
    until = time.monotonic() + GRACEFUL_STOP_SECONDS
    while active and time.monotonic() < until:
        active = [entry for entry in active if pid_matches(entry)]
        if active:
            time.sleep(0.25)
    return active


def require_free_ports(services, environment):
    ports = {}
    for service in services:
        port = int(environment.get(service.port_env, service.port))
        if port < 1024 or port > 65535 or port in ports.values():
            raise RuntimeError(f"{service.name} 端口无效或重复")
        with socket.socket() as test:
            test.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            try:
                test.bind(("127.0.0.1", port))
            except OSError:
                raise RuntimeError(f"回环端口 {port} 已被使用") from None
        ports[service.name] = port
    return ports


def start(profile, state_file):
    services = PROFILES[profile]
    for service in services:
        if not service.jar.is_file():
            raise RuntimeError(f"缺少 {service.name} 制品，请先构建 V2 reactor")
    environment = dict(os.environ, BIZATLAS_V2_BIND_ADDRESS="127.0.0.1",
                       BIZATLAS_V2_AUTHORITY_GOVERNANCE_ENABLED="false")
    # 宿主 JVM 看不到业务容器配额。默认限制每个回环进程的堆和线程池 CPU 基数，保留显式参数。
    environment.setdefault("JAVA_TOOL_OPTIONS", "-Xmx256m -XX:ActiveProcessorCount=2")
    if not environment.get("BIZATLAS_V2_ISSUER"):
        raise RuntimeError("缺少 V2 OIDC 发行者配置")
    ports = require_free_ports(services, environment)
    environment["BIZATLAS_V2_CATALOG_ORIGIN"] = f"http://127.0.0.1:{ports['catalog']}"
    if "authority" in ports:
        environment["BIZATLAS_V2_AUTHORITY_ORIGIN"] = f"http://127.0.0.1:{ports['authority']}"
    environment["BIZATLAS_V2_REFERENCE_ROUTES_ENABLED"] = str(profile != "foundation").lower()
    environment["BIZATLAS_V2_ASSISTANT_ROUTE_ENABLED"] = str("assistant" in ports).lower()
    for name in ("search", "graph", "resource", "assistant"):
        if name in ports:
            environment[f"BIZATLAS_V2_{name.upper()}_ORIGIN"] = f"http://127.0.0.1:{ports[name]}"
    if "assistant" in ports:
        environment["BIZATLAS_V2_AI_GRAPH_ORIGIN"] = environment["BIZATLAS_V2_GRAPH_ORIGIN"]
        environment.setdefault("BIZATLAS_V2_AI_CATALOG_ORIGIN", environment["BIZATLAS_V2_CATALOG_ORIGIN"])
    if "planning" in ports:
        environment.setdefault("BIZATLAS_V2_PLANNING_ORIGIN", f"http://127.0.0.1:{ports['planning']}")
    if profile == "full-read":
        # 全量进程演练固定为只读，独立写入继续使用已批准的隔离配置。
        environment["BIZATLAS_V2_PLANNING_WRITE_ENABLED"] = "false"
        environment["BIZATLAS_V2_PRODUCTION_DRAFT_WRITE_ENABLED"] = "false"
        environment["BIZATLAS_V2_ASSISTANT_HISTORY_WRITE_ENABLED"] = "false"
    java_home = environment.get("JAVA_HOME")
    java = str(Path(java_home) / "bin/java") if java_home else "java"
    run = secrets.token_hex(10)
    marker = f"-Dbizatlas.local.run={run}"
    logs = RUNTIME / run
    logs.mkdir()
    entries = []
    processes = []
    print(f"运行日志 {logs}", flush=True)
    try:
        for service in services:
            service_environment = dict(environment)
            if service.name != "assistant":
                service_environment.pop("DEEPSEEK_API_KEY", None)
                service_environment.pop("OPENAI_API_KEY", None)
            if service.name != "search":
                service_environment.pop("DASHSCOPE_API_KEY", None)
                service_environment.pop("BIZATLAS_V2_SEARCH_OPENAI_API_KEY", None)
            with (logs / f"{service.name}.log").open("wb") as output:
                process = subprocess.Popen([java, marker, "-jar", str(service.jar), *service.arguments],
                                           cwd=ROOT, env=service_environment, stdin=subprocess.DEVNULL,
                                           stdout=output, stderr=subprocess.STDOUT, start_new_session=True)
            processes.append(process)
            port = ports[service.name]
            entries.append({"name": service.name, "pid": process.pid, "port": port, "marker": marker, "jar": str(service.jar)})
            writing_state(state_file, entries)
            deadline = time.monotonic() + 55
            while not ready(port):
                if process.poll() is not None or time.monotonic() >= deadline:
                    raise RuntimeError(f"{service.name} 启动失败或就绪超时")
                time.sleep(0.3)
            if process.poll() is not None:
                raise RuntimeError(f"{service.name} 在就绪后退出")
            print(f"{service.name} 已就绪 http://127.0.0.1:{port}", flush=True)
    except BaseException:
        remaining = stop(entries)
        writing_state(state_file, remaining)
        for process in processes:
            process.poll()
        raise


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=("start", "status", "stop"))
    parser.add_argument("--profile", choices=PROFILES, default="foundation")
    args = parser.parse_args()
    os.umask(0o077)
    RUNTIME.mkdir(parents=True, exist_ok=True)
    state = RUNTIME / "processes.json"
    with (RUNTIME / "launcher.lock").open("a") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        entries = json.loads(state.read_text()) if state.exists() else []
        if args.action == "start":
            if any(pid_matches(entry) for entry in entries):
                raise RuntimeError("已登记的 V2 实例仍在运行")
            start(args.profile, state)
        elif args.action == "stop":
            remaining = stop(entries)
            writing_state(state, remaining)
            if remaining:
                raise RuntimeError("有 V2 进程尚未响应停止信号，登记已保留")
            print("已停止当前 V2 本地实例")
        else:
            states = [(entry, pid_matches(entry) and ready(entry["port"])) for entry in entries]
            for entry, online in states:
                print(f"{entry['name']} {'就绪' if online else '不可用'} http://127.0.0.1:{entry['port']}")
            if not states:
                print("当前无登记的 V2 本地实例")
            return 0 if states and all(online for _, online in states) else 1
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (OSError, RuntimeError, ValueError) as failure:
        print(failure, file=sys.stderr)
        sys.exit(1)
