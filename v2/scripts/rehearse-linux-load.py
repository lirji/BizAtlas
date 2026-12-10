"""在专用 Compose 上校准并运行本地或企业扩展混合业务负载。"""

import argparse
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
from hashlib import sha256
from importlib import import_module
import json
import math
import os
from pathlib import Path
import re
import subprocess
from threading import Event, Lock
from time import monotonic
from urllib.error import HTTPError
from urllib.parse import urlencode, urlsplit
from urllib.request import ProxyHandler, Request, build_opener
from uuid import uuid4
import sys

release = import_module("verify-reference-release")
capacity = import_module("rehearse-reference-capacity")
search_checks = import_module("verify-global-search")
resources = import_module("sample-runtime-topology")

STEADY_SECONDS = 7200
LOCAL_MINUTES = range(30, 61)
LOCAL_READ_WORKERS = 4
LOCAL_READ_RPS = 8
KEYWORD_P95_MS = 600
MAX_REPLY = 1024 * 1024
PROJECT = re.compile(r"bizatlas-v2-acceptance(?:-[a-z0-9][a-z0-9-]{0,24})?")
FIXTURE_SCOPES = {"assistant.model.external", "assistant.model.openai", "search.embedding.external", "search.embedding.openai"}


def write_report(output, report):
    with output.open("x", encoding="utf-8") as stream:
        json.dump(report, stream, ensure_ascii=False, indent=2)
        stream.write("\n")


def private_json(path):
    release.require(path.is_file() and not path.is_symlink() and not path.stat().st_mode & 0o077,
                    "凭据文件必须为当前用户私有文件（chmod 600）")
    return json.loads(path.read_bytes())


def loopback_origin(origin):
    url = urlsplit(origin)
    release.require(url.scheme == "http" and url.hostname == "127.0.0.1" and url.port
                    and not any((url.username, url.password, url.query, url.fragment, url.path)),
                    "只接受不带路径的专用 HTTP 回环地址")
    return origin


class Credentials:
    """测试角色通过独立 Keycloak 自动换发短期令牌，令牌与口令不进入证据。"""

    def __init__(self, origin, realm, document):
        self.origin = loopback_origin(origin)
        release.require(re.fullmatch(r"bizatlas-v2(?:-acceptance(?:-[a-z0-9-]+)?)?", realm),
                        "只接受候选专用 Realm")
        release.require(document.get("issuer", origin + "/realms/" + realm) == origin + "/realms/" + realm,
                        "身份配置绑定不同的候选签发方")
        self.path = f"/realms/{realm}/protocol/openid-connect/token"
        self.document = document
        self.tokens = {}
        self.lock = Lock()

    def bearer(self, role):
        with self.lock:
            token, until = self.tokens.get(role, ("", 0))
            if monotonic() < until:
                return token
            credentials = self.document["users"][role]
            scopes = {"openid", *credentials["scope"].split()}
            release.require(not FIXTURE_SCOPES & scopes, "混合窗口的身份不能申请模型外发权限")
            data = urlencode({"grant_type": "password", "client_id": self.document["clientId"],
                              "client_secret": self.document["clientSecret"],
                              "username": credentials["username"], "password": credentials["password"],
                              "scope": " ".join(sorted(scopes))}).encode()
            status, body = fetch(self.origin, self.path, "POST", data=data)
            reply = json.loads(body)
            release.require(status == 200 and scopes - {"openid"} <= set(reply.get("scope", "").split())
                            and not FIXTURE_SCOPES & set(reply.get("scope", "").split())
                            and reply.get("expires_in", 0) > 30 and reply.get("access_token"),
                            "候选身份未取得所需权限或带有外发权限")
            token = reply["access_token"]
            self.tokens[role] = (token, monotonic() + reply["expires_in"] - 30)
            return token


def fetch(origin, path, method, token=None, media="application/json", data=None, command=None, limit=MAX_REPLY):
    url = urlsplit(path)
    release.require(path.startswith("/") and not path.startswith("//") and not url.scheme and not url.netloc
                    and not url.fragment, "业务请求必须是固定来源的相对路径")
    headers = {"Accept": media}
    if token:
        headers["Authorization"] = "Bearer " + token
    if data is not None:
        headers["Content-Type"] = "application/json" if token else "application/x-www-form-urlencoded"
    if command:
        headers["Idempotency-Key"] = command
    opener = build_opener(ProxyHandler({}), release.NoRedirect())
    request = Request(origin + path, data=data, method=method, headers=headers)
    try:
        response = opener.open(request, timeout=15)
    except HTTPError as error:
        response = error
    with response:
        body = response.read(limit + 1)
        release.require(len(body) <= limit, "业务响应超出读取预算")
        if 200 <= response.status < 300 and response.status != 204:
            release.require(response.headers.get_content_type() == media, "业务响应媒体类型不符")
        return response.status, body


def binding(service, origin, project, topology):
    port = urlsplit(loopback_origin(origin)).port
    containers = topology[service]
    matching = 0
    for container in containers:
        record = json.loads(resources.docker("inspect", "--type", "container", container))[0]
        labels = record["Config"]["Labels"]
        release.require(labels["com.docker.compose.project"] == project, "容器不属于许可的候选项目")
        for ports in record["NetworkSettings"]["Ports"].values():
            matching += sum(row["HostIp"] == "127.0.0.1" and int(row["HostPort"]) == port for row in ports or [])
    release.require(matching == 1, f"{service} 端口须由候选容器实际发布")


def governance_command(args, phase, ordinal, *, verify_tail=False):
    script = Path(__file__).with_name("verify-rehearsal-governance.py")
    filename = f"{phase}-{ordinal:03}"
    output = args.output / (filename + ".json")
    command = [sys.executable, str(script), phase, "--env-file", str(args.env_file),
               "--project", args.project, "--output", str(output)]
    if args.local_minutes:
        command.extend(["--profile", "local"])
    if phase == "round":
        # 每轮新的稳定标识贯穿草稿、审核、发行和撤回，不复用已有业务交易。
        command.extend(["--run-id", str(uuid4()), "--config", str(args.governance_config)])
    if verify_tail:
        command.append("--verify-tail")
    timeout = 480 if args.local_minutes else 300
    with (args.output / (filename + ".log")).open("xb") as stream:
        subprocess.run(command, stdout=stream, stderr=subprocess.STDOUT, timeout=timeout if phase == "round" else 120 if verify_tail else 60,
                       check=True)
    result = json.loads(output.read_bytes())
    expected = "passed" if phase == "round" else "observed"
    release.require(result["state"] == expected and result["project"] == args.project, "治理子阶段状态不符")
    return result


def message_lag(receipt):
    rows = tuple(queue for flow in receipt["watermarks"].values() for queue in flow["common"])
    release.require(rows and all(0 <= row["nextOffset"] <= row["observedEnd"] for row in rows),
                    "共同队列及位点不能为空或反向")
    return max(row["observedEnd"] - row["nextOffset"] for row in rows)


def valid_search_page(page):
    rows = page["items"]
    references = {f'{row["ref"]["id"]}@{row["ref"]["version"]}' for row in rows}
    return (page["sequence"] == 81 and page["policyEpoch"] > 0 and 0 < len(rows) <= search_checks.PAGE_SIZE
            and page["total"] >= len(rows) == len(references)
            and all(search_checks.precise_reference(ref) for ref in references)
            and all(row["ref"]["workspace"] == "reference" for row in rows))


def assistant_answer(raw):
    events = []
    for block in raw.decode().replace("\r\n", "\n").split("\n\n"):
        name = next((line[6:].strip() for line in block.splitlines() if line.startswith("event:")), "")
        if name:
            data = "\n".join(line[5:].strip() for line in block.splitlines() if line.startswith("data:"))
            # 网关透传纯文本进度阶段，最终答案才按 JSON 契约检查。
            events.append((name, json.loads(data) if name == "answer" else data))
    answers = [payload for name, payload in events if name == "answer"]
    return (len(answers) == 1 and any(name == "progress" and payload for name, payload in events)
            and not any(name == "error" for name, _ in events)
            and answers[0]["sequence"] == 81 and bool(answers[0]["evidence"])
            and answers[0].get("model") is None)


class Observations:
    def __init__(self):
        self.lock = Lock()
        self.rows = {}

    def sample(self, label, start, status):
        with self.lock:
            successes, errors = self.rows.setdefault(label, ([], Counter()))
            if status == "OK":
                successes.append((monotonic() - start) * 1000)
            else:
                errors[status] += 1

    def summary(self):
        output = {}
        for label, (successes, errors) in sorted(self.rows.items()):
            successes.sort()
            output[label] = {"success": len(successes), "errors": dict(errors),
                             "errorRate": sum(errors.values()) / (len(successes) + sum(errors.values())),
                             "millis": {f"p{p}": round(successes[math.ceil(p * len(successes) / 100) - 1], 2)
                                        for p in (50, 95, 99)} if successes else {}}
        return output


def measure(args, credentials, sampler):
    suite = capacity.checks(args.png_sha256)
    for label, query in search_checks.QUERY_SAMPLES.items():
        params = urlencode({"view": "facets", **query}, doseq=True)
        suite[label] = (f"/api/v2/search/reference/releases/81/knowledge-page?{params}", "application/json",
                        release.MAX_ASSET_BYTES, valid_search_page)
    question = json.dumps({"question": "APS 排程负荷率怎样计算？"}, ensure_ascii=False).encode()
    suite["assistant"] = ("/api/v2/assistant/reference/releases/81/answers/stream", "text/event-stream",
                          MAX_REPLY, assistant_answer)
    readers = list(suite)
    credentials.bearer("baseline")
    credentials.bearer("assistant")
    stop = Event()
    observations = Observations()
    cycles = Counter()
    queue_lags = []
    final_caught_up = False

    def read(label):
        start = monotonic()
        path, media, limit, verify = suite[label]
        try:
            role = label if label == "assistant" else "baseline"
            code, body = fetch(args.gateway, path, "POST" if label == "assistant" else "GET",
                               credentials.bearer(role), media, question if label == "assistant" else None, limit=limit)
            result = f"HTTP_{code}"
            if code == 200:
                result = "OK" if verify(json.loads(body) if media == "application/json" else body) else "MISMATCH"
        except (OSError, ValueError, KeyError, IndexError, TypeError) as failure:
            result = type(failure).__name__
        return start, result

    warmup = {label: read(label)[1] for label in readers}
    write_report(args.output / "warmup.json", warmup)
    release.require(all(status == "OK" for status in warmup.values()), f"业务预热未通过 {warmup}")
    sampler.start()
    opened = datetime.now(timezone.utc).isoformat()
    start = monotonic()
    deadline = start + args.seconds
    steady = not args.calibrate

    def running():
        return not stop.is_set() and sampler.active() and monotonic() < deadline

    def worker(index):
        ordinal = index
        while running():
            # 助手与治理走独立队列，持续压测不以模型并发挤占网关的读预算。
            label = readers[ordinal % (len(readers) - 1)]
            started, result = read(label)
            observations.sample(label, started, result)
            ordinal += 1
            stop.wait(max(0, args.workers / args.requests_per_second - (monotonic() - started)))

    def assistant_worker():
        while running():
            started, result = read("assistant")
            observations.sample("assistant", started, result)
            stop.wait(min(3, max(0, deadline - monotonic())))

    def write_worker():
        while running():
            started = monotonic()
            try:
                governance_command(args, "round", cycles["complete"] + 1)
            except (OSError, ValueError, KeyError, subprocess.SubprocessError):
                observations.sample("governance", started, "FAIL")
                cycles["failed"] += 1
                stop.set()
                return
            observations.sample("governance", started, "OK")
            cycles["complete"] += 1
            stop.wait(max(0, min(started + args.workflow_interval, deadline) - monotonic()))

    def monitor_worker():
        while running():
            started = monotonic()
            try:
                receipt = governance_command(args, "positions", len(queue_lags) + 1)
                queue_lags.append(message_lag(receipt))
                observations.sample("messageWatermark", started, "OK")
            except (OSError, ValueError, KeyError, subprocess.SubprocessError):
                observations.sample("messageWatermark", started, "FAIL")
                stop.set()
                return
            stop.wait(max(0, min(started + 30, deadline) - monotonic()))

    with ThreadPoolExecutor(max_workers=args.workers + 3) as pool:
        tasks = [pool.submit(worker, index) for index in range(args.workers)]
        tasks.append(pool.submit(assistant_worker))
        if args.governance_config:
            tasks.append(pool.submit(write_worker))
            tasks.append(pool.submit(monitor_worker))
        try:
            for task in tasks:
                task.result()
        finally:
            stop.set()
    elapsed = monotonic() - start
    if args.governance_config and cycles["complete"] and queue_lags:
        receipt = governance_command(args, "positions", len(queue_lags) + 1, verify_tail=True)
        queue_lags.append(message_lag(receipt))
        final_caught_up = receipt["relevantEventsCaughtUp"] is True
    metrics = observations.summary()
    resource_report = sampler.finish(elapsed >= args.seconds)
    keyword_routes = {"search", "focusedKeyword", "broadKeyword", "filteredKeyword"}
    keyword_pass = all(metrics.get(route, {}).get("millis", {}).get("p95", float("inf")) < KEYWORD_P95_MS
                       for route in keyword_routes)
    reads_pass = all(metrics.get(label, {}).get("success", 0) > 0 for label in readers)
    errors = sum(sum(row["errors"].values()) for row in metrics.values())
    read_count = sum(metrics.get(label, {}).get("success", 0) for label in readers if label != "assistant")
    all_pass = (reads_pass and keyword_pass and errors == 0 and not cycles["failed"]
                and elapsed >= args.seconds and resource_report["isolationVerified"]
                and resource_report["elapsedSeconds"] >= args.seconds
                and (not steady or cycles["complete"] >= 2 and len(queue_lags) >= 2 and final_caught_up))
    return {"state": "PASS" if all_pass else "FAIL", "mode": "STEADY" if steady else "CALIBRATION",
            "acceptanceScope": "mac-docker-local" if args.local_minutes else "enterprise-extension",
            "startedAt": opened, "closedAt": datetime.now(timezone.utc).isoformat(),
            "release": 81, "project": args.project, "durationSeconds": round(elapsed, 3),
            "targetSeconds": args.seconds, "readClients": args.workers, "targetReadRps": args.requests_per_second,
            "achievedReadRps": round(read_count / elapsed, 3),
            "achievedRps": round(sum(row["success"] + sum(row["errors"].values()) for row in metrics.values()) / elapsed, 3),
            "workflowCycles": dict(cycles), "watermarkSamples": len(queue_lags),
            "maxObservedBrokerOffsetGap": max(queue_lags, default=None),
            "finalObservedBrokerOffsetGap": queue_lags[-1] if queue_lags else None,
            "finalRelevantEventsCaughtUp": final_caught_up,
            "workload": metrics, "keywordRoutes": sorted(keyword_routes), "keywordP95LimitMs": KEYWORD_P95_MS, "resources": resource_report}


class Sampler:
    def __init__(self, args):
        self.output = args.output / "topology.jsonl"
        self.command = [sys.executable, str(Path(resources.__file__)), "--topology", str(args.topology),
                        "--isolated-project", args.project, "--duration-seconds", str(args.seconds + 5),
                        "--interval-seconds", str(min(15, args.seconds)), "--output", str(self.output)]
        if args.local_minutes:
            self.command.extend(["--scope", "local"])
        self.log = args.output / "sampler.log"
        self.process = None

    def start(self):
        with self.log.open("xb") as stream:
            self.process = subprocess.Popen(self.command, stdout=stream, stderr=stream)
        until = monotonic() + 30
        while monotonic() < until and self.active():
            if self.output.exists() and self.output.stat().st_size:
                return
            Event().wait(0.25)
        raise RuntimeError("容器采样未启动")

    def active(self):
        return self.process.poll() is None

    def finish(self, completed_window):
        if completed_window:
            self.process.wait(timeout=90)
        else:
            self.close()
        with self.output.open(encoding="utf-8") as stream:
            records = [json.loads(line) for line in stream]
        final = records[-1]
        return {"file": self.output.name, "sha256": sha256(self.output.read_bytes()).hexdigest(),
                "elapsedSeconds": final.get("elapsedSeconds"),
                "samples": sum(row.get("event") == "sample" for row in records),
                "peakSampledWorkingSetBytes": max((row["workingSetBytes"] for row in records if row.get("event") == "sample"), default=None),
                "isolationVerified": (self.process.returncode == 0 and final.get("event") == "complete"
                                      and final.get("isolationVerified") is True)}

    def close(self):
        if self.process is not None and self.active():
            self.process.terminate()
            try:
                self.process.wait(timeout=5)
            except subprocess.TimeoutExpired:
                self.process.kill()
                self.process.wait()


def parse_args(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--project", required=True)
    parser.add_argument("--gateway", default="http://127.0.0.1:28811")
    parser.add_argument("--keycloak", default="http://127.0.0.1:28819")
    parser.add_argument("--realm", default="bizatlas-v2")
    for name in ("topology", "credentials", "output"):
        parser.add_argument("--" + name, type=Path, required=True)
    parser.add_argument("--governance-config", type=Path)
    parser.add_argument("--env-file", type=Path)
    parser.add_argument("--png-sha256", required=True)
    parser.add_argument("--workers", type=int, metavar="CLIENTS")
    parser.add_argument("--requests-per-second", type=int, choices=range(1, 201), metavar="1–200")
    parser.add_argument("--workflow-interval", type=int, default=300, choices=range(10, 601), metavar="10–600")
    parser.add_argument("--calibrate", type=int, choices=range(10, 601), metavar="SECONDS")
    parser.add_argument("--local-minutes", type=int, choices=LOCAL_MINUTES, metavar="30–60",
                        help="选用 Mac + Docker 必要拓扑。可同时使用 --calibrate 做短测")
    args = parser.parse_args(argv)
    if args.local_minutes:
        choices = (4, 8) if args.calibrate else (4,)
        args.workers = LOCAL_READ_WORKERS if args.workers is None else args.workers
        args.requests_per_second = args.requests_per_second or LOCAL_READ_RPS
        args.seconds = args.calibrate or args.local_minutes * 60
    else:
        choices = (10, 20, 50)
        args.workers = 20 if args.workers is None else args.workers
        args.requests_per_second = args.requests_per_second or 30
        args.seconds = args.calibrate or STEADY_SECONDS
    if args.workers not in choices:
        parser.error(f"当前验收场景的客户端数必须为 {choices}")
    if not (PROJECT.fullmatch(args.project) and release.SHA256.fullmatch(args.png_sha256)
            and (args.governance_config or args.calibrate)
            and bool(args.governance_config) == bool(args.env_file)):
        parser.error("需要专用项目、R81 原图摘要和稳态构拟业务工作流")
    return parser, args


def main():
    parser, args = parse_args()
    sampler = Sampler(args)
    try:
        credentials = Credentials(args.keycloak, args.realm, private_json(args.credentials))
        if args.governance_config:
            private_json(args.governance_config)
            release.require(args.env_file.is_file() and not args.env_file.stat().st_mode & 0o077,
                            "专用 Compose env 文件必须为当前用户私有文件")
        topology_bytes = args.topology.read_bytes()
        topology = json.loads(topology_bytes)
        for service, origin in (("gateway", args.gateway), ("keycloak", args.keycloak)):
            binding(service, origin, args.project, topology)
        scope = "local" if args.local_minutes else "enterprise"
        identities = resources.read_topology(args.topology, scope=scope)
        release.require(not resources.isolation_violations(identities, {args.project}, scope=scope), "目标容器隔离未通过")
        os.umask(0o077)
        args.output.mkdir()
        try:
            report = measure(args, credentials, sampler)
            release.require(args.topology.read_bytes() == topology_bytes, "拓扑清单在混合负载期间发生变化")
            report["topologySha256"] = sha256(topology_bytes).hexdigest()
        except (OSError, ValueError, KeyError, TypeError, RuntimeError, subprocess.SubprocessError) as failure:
            write_report(args.output / "load.json", {"state": "FAIL", "errorType": type(failure).__name__})
            raise
        write_report(args.output / "load.json", report)
    except (OSError, ValueError, KeyError, TypeError, RuntimeError, subprocess.SubprocessError) as failure:
        parser.exit(1, f"混合负载未通过 · {type(failure).__name__} · 查看私有证据目录\n")
    finally:
        sampler.close()
    return int(report["state"] != "PASS")


if __name__ == "__main__":
    raise SystemExit(main())
