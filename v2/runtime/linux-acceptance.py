"""准备、预检及运行 BizAtlas V2 本机或企业扩展验收拓扑。"""

import argparse
import base64
import fcntl
import hashlib
import hmac
import io
import ipaddress
import json
import os
import platform
import re
import runpy
import shutil
import socket
import stat
import subprocess
import sys
import tempfile
import time
from datetime import datetime, timezone
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode
from urllib.request import HTTPRedirectHandler, ProxyHandler, Request, build_opener
from zipfile import ZipFile

RUNTIME = Path(__file__).resolve().parent
V2 = RUNTIME.parent
SUPPORT = RUNTIME / "acceptance"
COMPOSE_FILE = RUNTIME / "compose.acceptance.yaml"
LOCAL_COMPOSE_FILE = RUNTIME / "compose.acceptance.local.yaml"
SAMPLE = runpy.run_path(str(V2 / "scripts" / "sample-runtime-topology.py"))
RUNTIME_STORAGE = runpy.run_path(str(V2 / "scripts" / "runtime_storage.py"))
BUILD = runpy.run_path(str(V2 / "scripts" / "build-runtime-image.py"))
ROCKET_SHA512 = "21555d9bd79792ac89f246566f19f58e300784c59b96289fd0c74db14787861081fb60ebb95cf541bf20a3e508bf3b70feb9596ea3ba6dc5dc88fa6081f00577"
SMARTCN_SHA512 = "f396c6b0c269b34847e99dce50034053190733c67a136c2abeed34b99994484d55d7bcbb292805aa77d755867d2f4667bf9fe35ba4aee7285df215babeb0d12a"
XXL_SHA256 = "0ab12dbda74de586dd71a044f52136ae17ebfcde82ee8e5693a689a34f56b600"
XXL_GROUP = "bizatlas-v2-projection-reconciliation"
XXL_ADDRESS = "http://projection-reconciliation:29886/"
XXL_DEFAULT_DATA = "-- ================== for default data =================="
XXL_FACTORY_PASSWORD_SHA256 = "8d969eef6ecad3c29a3a629280e686cf0c3f5d5a86aff3ca12020c923adc6c92"
XXL_JOBS = (
    ("referenceReconciliationDispatch", "投影对账请求投递", "SHARDING_BROADCAST", 18),
    ("referenceReconciliationConsume", "投影对账事件消费", "FIRST", 20),
)
PROJECT = re.compile(r"bizatlas-v2-acceptance(?:-[a-z0-9]{1,18})?")
HEX = re.compile(r"[0-9a-f]{64}")
SECRET = re.compile(r"[A-Za-z0-9_-]{24,128}")
TOPICS = ("bizatlas_v2_knowledge_governance_acceptance", "bizatlas_v2_reference_reconciliation_acceptance")
STORAGE = ("mysql", "redis", "elasticsearch", "neo4j", "rocketmq-nameserver", "rocketmq", "minio", "nacos")
SUPPLEMENTS = {
    "observability": ("otel", "prometheus", "loki", "tempo", "grafana"),
    "replicas": ("catalog-replica", "authority-replica"),
}
INFRA = STORAGE + SUPPLEMENTS["observability"]
RECOVERY = ("keycloak", "authority", "catalog", "search", "graph", "resource")
APPLICATIONS = ("gateway", "catalog", "authority", "search", "graph", "resource", "assistant", "planning",
                "production", "projection-reconciliation", "web")
LOCAL_START_GROUPS = (("authority", "catalog", "planning"), ("search", "graph", "resource"),
                      ("assistant", "production"), ("projection-reconciliation",), ("gateway", "web"))
IDENTITY_AND_SCHEDULER = ("keycloak", "xxl-job")
LOCAL_REQUIRED = set(STORAGE + APPLICATIONS + IDENTITY_AND_SCHEDULER)
MIB = 1024 ** 2
GIB = 1024 ** 3
LOCAL_PROBE_IMAGE = "redis:7.4.12-alpine"
LOCAL_MINIO_ID = "sha256:14cea493d9a34af32f524e538b8346cf79f3321eff8e708c1e2960462bd8936e"
HEALTH_HTTP = {
    "keycloak": "http://keycloak:9000/health/ready",
    "xxl-job": "http://xxl-job:8080/auth/login",
    "otel": "http://otel:13133/health/ready",
    "prometheus": "http://prometheus:9090/-/ready",
    "loki": "http://loki:3100/ready",
    "tempo": "http://tempo:3200/ready",
    "minio": "http://minio:9000/minio/health/ready",
    "grafana": "http://grafana:3000/api/health",
}
ROLE_ALIASES = {"catalog-replica": "catalog", "authority-replica": "authority", "rocketmq-nameserver": "rocketmq"}


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


HTTP = build_opener(ProxyHandler({}), NoRedirect())


def execute(args, *, data=None, capture=False, quiet_errors=False, timeout=60, env=None):
    return subprocess.run(args, input=data, stdout=subprocess.PIPE if capture else None,
                          stderr=subprocess.PIPE if quiet_errors else None,
                          check=True, timeout=timeout, env=env)


def digest(path, algorithm="sha256"):
    with path.open("rb") as source:
        return hashlib.file_digest(source, algorithm).hexdigest()


def durable_text(path, content):
    # 容器读取新配置前先持久化内容及目录项，保留同一磁盘的原子替换语义。
    with tempfile.NamedTemporaryFile(mode="w", encoding="utf-8", dir=path.parent, delete=False) as output:
        temporary = Path(output.name)
        try:
            output.write(content)
            output.flush()
            os.fsync(output.fileno())
            temporary.replace(path)
            directory = os.open(path.parent, os.O_RDONLY)
            try:
                os.fsync(directory)
            finally:
                os.close(directory)
        finally:
            temporary.unlink(missing_ok=True)


def env_values(path):
    if not path.is_file() or stat.S_IMODE(path.stat().st_mode) & 0o077:
        raise ValueError("需要仅文件所有者可读的环境文件")
    values = {}
    for number, line in enumerate(path.read_text().splitlines(), 1):
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        name, equals, value = line.partition("=")
        if not equals or not re.fullmatch(r"ACCEPTANCE_[A-Z0-9_]+", name) or name in values or any(
                char in value for char in ('$', '"', "'", "\\", "\0")):
            raise ValueError(f"环境文件第 {number} 行需要唯一的 ACCEPTANCE_ 配置和值")
        values[name] = value
    return values


def local_http(port, path, method="GET", data=None, headers=None, *, timeout=15):
    request = Request(f"http://127.0.0.1:{port}{path}", data=data, headers=headers or {}, method=method)
    with HTTP.open(request, timeout=timeout) as reply:
        return reply.read(1024 * 1024)


def normalize_roles(services):
    roles = {}
    for name, identity in services.items():
        role = ROLE_ALIASES.get(name, name)
        roles.setdefault(role, []).append(identity)
    return roles


def topic_queues(raw):
    # RocketMQ 5.5.1 的 topicRoute 以未加引号的数字输出 brokerAddrs 键，queueDatas 本身为 JSON。
    field = re.search(r'"queueDatas"\s*:\s*(?=\[)', raw)
    if field is None:
        raise ValueError("RocketMQ 路由缺少物理队列清单")
    rows, _ = json.JSONDecoder().raw_decode(raw, idx=field.end())
    return rows


def compose_budget(config, profile):
    for service in config["services"].values():
        if any(name in ("DEEPSEEK_API_KEY", "DASHSCOPE_API_KEY", "OPENAI_API_KEY", "BIZATLAS_V2_SEARCH_OPENAI_API_KEY") for name in service.get("environment", {})):
            raise ValueError("独立验收配置意外包含外部模型凭据")
    return SAMPLE["compose_plan"](io.StringIO(json.dumps(config)), scope=profile)


class Window:
    project_pattern = PROJECT
    realm = "bizatlas-v2"
    issuer_ready_seconds = None
    xxl_ready_seconds = None
    http_health_timeouts = {}
    nacos_identity = {"namespaceId": "bizatlas-v2-acceptance", "namespaceName": "BizAtlas V2 Acceptance"}
    bucket = "bizatlas-v2-acceptance"
    topics = TOPICS
    index_patterns = ("bizatlas-v2-reference-sandbox-acceptance-r*", "bizatlas-v2-acceptance-reference-r*")

    def allowed_port(self, service, port):
        return port != 15173

    def __init__(self, args):
        self.args = args
        self.local = args.profile == "local"
        self.files = (COMPOSE_FILE, LOCAL_COMPOSE_FILE) if self.local else (COMPOSE_FILE,)
        self.supplements = set(args.supplement) if self.local else set(SUPPLEMENTS)
        self.infra = INFRA if "observability" in self.supplements else STORAGE
        self.values = env_values(args.env_file)
        if not self.project_pattern.fullmatch(args.project):
            raise ValueError("项目名须为 bizatlas-v2-acceptance 或其专用后缀")
        if any(key in ("ACCEPTANCE_IMAGE_TAG", "ACCEPTANCE_ES_READ_KEY", "ACCEPTANCE_ES_WRITE_KEY",
                       "ACCEPTANCE_LOCAL_TELEMETRY")
               for key in self.values):
            raise ValueError("镜像标识和索引凭据由 images 或 configure 回执注入")
        self.private = args.evidence_dir.resolve()
        self.private.mkdir(mode=0o700, parents=True, exist_ok=True)
        if stat.S_IMODE(self.private.stat().st_mode) & 0o077:
            raise ValueError("验收证据目录需要 chmod 700")
        self.generated = self.private / f"{args.project}-runtime.env"
        self.generated.touch(mode=0o600, exist_ok=True)
        self.runtime = {}
        self.config = None
        self.freeze_manifest = self.private / f"{args.project}-candidate.json"
        self.assets = Path(self.values["ACCEPTANCE_ASSETS_DIR"])
        self.web = Path(self.values["ACCEPTANCE_WEB_DIST"])

    def load(self):
        self.runtime = env_values(self.generated)
        self.config = json.loads(self.compose("config", "--format", "json", capture=True).stdout)

    def compose(self, *args, **options):
        cmd = ["docker", "compose", "--project-name", self.args.project,
               "--env-file", str(self.args.env_file.resolve()), "--env-file", str(self.generated)]
        for path in self.files:
            cmd.extend(("--file", str(path)))
        if self.local:
            cmd.extend(("--parallel", "2"))
            for profile in sorted(self.supplements):
                cmd.extend(("--profile", profile))
            options["env"] = os.environ | self.local_compose_environment()
        return execute([*cmd, *args], **options)

    def local_compose_environment(self):
        return {"ACCEPTANCE_LOCAL_TELEMETRY": str("observability" in self.supplements).lower()}

    def docker(self, *args, **options):
        return execute(["docker", *args], **options)

    def receipt(self, event, content):
        path = self.private / f"{event}-{datetime.now(timezone.utc):%Y%m%dT%H%M%S%f}.json"
        with path.open("x") as output:
            json.dump(content, output, indent=2, ensure_ascii=False)
            output.write("\n")
        print(path, flush=True)
        return path

    def port(self, service):
        return int(self.config["services"][service]["ports"][0]["published"])

    def guarded_services(self):
        identities = self.docker("ps", "-aq", "--filter", f"label=com.docker.compose.project={self.args.project}",
                                 capture=True).stdout.decode().split()
        if not identities:
            return {}
        values = json.loads(self.docker("inspect", *identities, capture=True).stdout)
        found = {}
        for item in values:
            labels = item["Config"]["Labels"]
            role = labels.get("com.docker.compose.service")
            files = labels.get("com.docker.compose.project.config_files", "").split(",")
            if files != [str(path) for path in self.files] or role in found:
                raise RuntimeError("同名项目含未登记容器，停止执行")
            if role not in self.config["services"]:
                inactive = {name for names in SUPPLEMENTS.values() for name in names}
                if self.local and role in inactive and not item["State"]["Running"]:
                    continue
                raise RuntimeError("同名项目含未登记或仍在运行的补充组容器，停止执行")
            found[role] = item
        return found

    def save_runtime(self, updates):
        updated = self.runtime | updates
        try:
            durable_text(self.generated, "".join(f"{key}={value}\n" for key, value in sorted(updated.items())))
        except OSError:
            # 替换成功而目录同步失败时，补偿方仍须按当前文件识别生效配置。
            self.runtime = env_values(self.generated)
            raise
        self.runtime = updated

    def require_assets(self):
        mandatory = (self.assets / "catalog.json", self.assets / "search.json", self.assets / "graph.json",
                     self.assets / "realm.json", self.assets / "media" / "manifest.json", self.web / "index.html")
        if any(not path.is_file() or path.is_symlink() for path in mandatory):
            raise ValueError("缺少冻结目录、检索、图谱、身份、素材或 Web 输入文件")
        graph_digest = json.loads(mandatory[2].read_bytes())["graphSha256"]
        if not HEX.fullmatch(graph_digest) or graph_digest != self.values.get("ACCEPTANCE_GRAPH_SHA256"):
            raise ValueError("ACCEPTANCE_GRAPH_SHA256 与冻结图的 canonical 摘要字段不符")
        if digest(mandatory[4]) != self.values.get("ACCEPTANCE_MEDIA_SHA256"):
            raise ValueError("ACCEPTANCE_MEDIA_SHA256 与冻结媒体 manifest 的文件摘要不符")
        realm = json.loads(mandatory[3].read_bytes())
        expected = f"http://127.0.0.1:{self.port('web')}/login/oauth2/code/bizatlas-v2-web"
        eligible = [client for client in realm.get("clients", [])
                    if client.get("clientId") == self.values.get("ACCEPTANCE_WEB_CLIENT_ID", "bizatlas-v2-web")]
        if realm.get("realm") != self.realm or len(eligible) != 1 or (
                eligible[0].get("redirectUris") != [expected] or
                eligible[0].get("secret") != self.values["ACCEPTANCE_WEB_CLIENT_SECRET"]):
            raise ValueError("冻结 realm 的发行者、回跳地址或浏览器应用凭据不匹配")
        if self.freeze_manifest.is_file():
            self.verify_frozen_assets(json.loads(self.freeze_manifest.read_text()))
        for key in ("ACCEPTANCE_NACOS_ADMIN_PASSWORD", "ACCEPTANCE_XXL_ADMIN_PASSWORD"):
            if not SECRET.fullmatch(self.values.get(key, "")):
                raise ValueError(f"{key} 需赋独立的 24–128 位安全凭据")
        for key, value in self.values.items():
            if key.endswith("_DB_PASSWORD") or key in ("ACCEPTANCE_DB_ROOT_PASSWORD", "ACCEPTANCE_REDIS_PASSWORD",
                                                         "ACCEPTANCE_MINIO_SECRET_KEY", "ACCEPTANCE_XXL_ACCESS_TOKEN"):
                if not SECRET.fullmatch(value):
                    raise ValueError(f"{key} 需赋独立的 24–128 位安全凭据")

    def verify_frozen_assets(self, receipt):
        snapshots = receipt["configurationAndSnapshotSha256"]
        names = ("catalog.json", "search.json", "graph.json", "media/manifest.json", "realm.json", "xxl-job.sql")
        files = [(self.assets / name, snapshots["assets/" + name]) for name in names]
        files.extend((path, snapshots[path.relative_to(V2.parent).as_posix()]) for path in self.files)
        web = receipt["web"]
        if "web/index.html" not in web:
            raise ValueError("候选回执没有 Web 入口摘要")
        for name, expected in web.items():
            relative = Path(name)
            if relative.parts[:1] != ("web",) or ".." in relative.parts or relative.is_absolute():
                raise ValueError("候选回执的 Web 路径无效")
            files.append((self.web.joinpath(*relative.parts[1:]), expected))
        for path, expected in files:
            if not HEX.fullmatch(expected) or not path.is_file() or path.is_symlink() or digest(path) != expected:
                raise ValueError(f"验收资产与冻结回执不符：{path.name}")

    def preflight(self, *, static=False, require_pass=False, services=None):
        planned, budget, violations = compose_budget(self.config, self.args.profile)
        for name, network in self.config["networks"].items():
            if name != "access" and not network.get("internal"):
                violations.append({"check": "privateEgress", "network": name})
        enabled = set(self.config["services"])
        if self.local:
            expected = LOCAL_REQUIRED.union(*(set(SUPPLEMENTS[name]) for name in self.supplements))
            if enabled != expected:
                violations.append({"check": "localComposeServices", "missing": sorted(expected - enabled),
                                   "unexpected": sorted(enabled - expected)})
            for name, service in self.config["services"].items():
                if float(service.get("cpus") or 0) <= 0:
                    violations.append({"check": "composeCpuLimit", "service": name})
        active = enabled
        if services is not None and self.local:
            # 只在分组启动时缩小本次预算，已经运行的同项目容器和实际依赖仍计入。
            active = self.running_services() | set(services)
            for name in tuple(active):
                self.add_dependencies(name, active)
            budget = sum(planned["services"][name]["memoryLimitBytes"] * planned["services"][name]["replicas"]
                         for name in active)
        used = set()
        oidc_port = self.port("keycloak")
        if oidc_port in (3306, 18811, 18812, 18813, 18814, 18818, 18820, 18822, 18824, 18825,
                         18832, 19000, 19283, 17687, 19876, 19885, 28811, 28825, 29886):
            violations.append({"check": "oidcRelayPort", "port": oidc_port})
        for name, service in self.config["services"].items():
            for port in service.get("ports", []):
                published = int(port["published"])
                if published in used or not 1024 <= published <= 65_535 or not self.allowed_port(name, published):
                    violations.append({"check": "invalidHostPort", "service": name, "port": published})
                used.add(published)
        active_ports = {int(port["published"]) for name in active
                        for port in self.config["services"][name].get("ports", [])}
        details = {"compose": planned, "candidateMemoryLimitBytes": budget, "profile": self.args.profile,
                   "scope": "compose-plan" if static else "mac-docker" if self.local else "linux-host",
                   "requiredServices": sorted(LOCAL_REQUIRED if self.local else enabled),
                   "plannedActiveServices": sorted(active), "supplements": sorted(self.supplements),
                   "fullScope": active == enabled}
        if not static:
            try:
                self.host_budget(details, violations, budget, active_ports, "elasticsearch" in active)
            except (OSError, subprocess.SubprocessError) as failure:
                violations.append({"check": "dockerPreflightUnavailable", "errorType": type(failure).__name__})
        details.update(passed=not violations, violations=violations)
        self.receipt("static" if static else "preflight", details)
        if require_pass and violations:
            raise RuntimeError("验收预检未通过，未启动目标拓扑")
        return not violations

    def add_dependencies(self, service, active):
        for dependency in self.config["services"][service].get("depends_on", {}):
            if dependency not in active:
                active.add(dependency)
                self.add_dependencies(dependency, active)

    def host_budget(self, details, violations, budget, ports, needs_elasticsearch):
        info = json.loads(self.docker("info", "--format", "{{json .}}", capture=True, timeout=20).stdout)
        reserve = (1280 if self.local else 1792) * MIB
        minimum_cpus = 4 if self.local else 8
        memory = info["MemTotal"]
        cpu = min(info["NCPU"], len(os.sched_getaffinity(0))) if hasattr(os, "sched_getaffinity") else info["NCPU"]
        host_architecture = platform.machine().lower()
        docker_architecture = info["Architecture"]
        context = self.docker("context", "show", capture=True).stdout.decode().strip()
        endpoint = self.docker("context", "inspect", context, "--format", "{{.Endpoints.docker.Host}}",
                               capture=True).stdout.decode().strip()
        details.update(dockerMemoryBytes=memory, dockerCpus=cpu, reserveBytes=reserve, hostOS=sys.platform,
                       hostArchitecture=host_architecture, dockerArchitecture=docker_architecture,
                       dockerContext=context, minimumCpus=minimum_cpus)
        minimum = budget + reserve
        if minimum > memory:
            violations.append({"check": "dockerMemoryLowerBound", "shortfallBytes": minimum - memory})
        if cpu < minimum_cpus:
            violations.append({"check": "dockerCpus", "required": minimum_cpus, "available": cpu})
        if self.local:
            if sys.platform != "darwin" or host_architecture not in ("arm64", "aarch64"):
                violations.append({"check": "hostPlatform", "required": "darwin/arm64"})
            if docker_architecture not in ("arm64", "aarch64"):
                violations.append({"check": "dockerPlatform", "required": "linux/arm64"})
        elif sys.platform != "linux":
            violations.append({"check": "hostOS", "required": "linux"})
        effective_endpoint = endpoint if self.local and os.environ.get("DOCKER_CONTEXT") else os.environ.get("DOCKER_HOST", endpoint)
        if info["OSType"] != "linux" or not effective_endpoint.startswith("unix://"):
            violations.append({"check": "localDockerSocket"})
        if violations:
            # 仅候选下界已超限时不采样其他项目的实时容器，避免干扰共享实例。
            details["otherWorkingSetSampled"] = False
            return
        current = self.guarded_services()
        initial = {value["Id"] for value in current.values() if value["State"]["Running"]}
        all_running = set(self.docker("ps", "-q", "--no-trunc", capture=True, timeout=20).stdout.decode().split())
        others = dict.fromkeys(all_running - initial)
        used = sum(row["workingSetBytes"] for row in SAMPLE["usage"](others).values())
        details.update(otherWorkingSetBytes=used, otherWorkingSetSampled=True)
        if minimum + used > memory:
            violations.append({"check": "dockerMemory", "shortfallBytes": minimum + used - memory})
        if self.local:
            self.local_disk_and_kernel(details, violations, needs_elasticsearch)
        else:
            sizes = {}
            for directory in (Path(info["DockerRootDir"]), self.private):
                try:
                    sizes[str(directory)] = shutil.disk_usage(directory).free
                except PermissionError:
                    violations.append({"check": "dockerStorageNotReadable", "path": str(directory)})
            minimum_disk_gib = 60 if self.runtime.get("ACCEPTANCE_IMAGE_TAG") else 100
            self.disk_budget(details, violations, sizes, minimum_disk_gib)
            kernel_setting = Path("/proc/sys/vm/max_map_count")
            self.check_mmap(violations, int(kernel_setting.read_text()) if kernel_setting.exists() else 0)
        owned_ports = {int(binding["HostPort"]) for row in current.values() if row["State"]["Running"]
                       for bindings in row["NetworkSettings"]["Ports"].values() for binding in bindings or []}
        for port in sorted(ports - owned_ports):
            with socket.socket() as test:
                test.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
                try:
                    test.bind(("127.0.0.1", port))
                except OSError:
                    violations.append({"check": "hostPortOccupied", "port": port})
        self.network_overlap(violations)

    def local_disk_and_kernel(self, details, violations, needs_elasticsearch):
        sizes = {"macEvidenceFilesystem": shutil.disk_usage(self.private).free}
        probe = "df -Pk / | awk 'NR == 2 {print $4}'; cat /proc/sys/vm/max_map_count"
        try:
            output = self.docker("run", "--rm", "--pull", "never", "--platform", "linux/arm64", "--network", "none",
                                 "--read-only", "--cap-drop", "ALL", "--security-opt", "no-new-privileges:true",
                                 "--user", "65534:65534", "--memory", "32m", "--cpus", "0.15", "--entrypoint", "sh",
                                 LOCAL_PROBE_IMAGE, "-ec", probe, capture=True, timeout=20).stdout
            available_kib, mmap_count = map(int, output.split())
        except (ValueError, subprocess.SubprocessError) as failure:
            violations.append({"check": "localDockerVmProbe", "image": LOCAL_PROBE_IMAGE,
                               "errorType": type(failure).__name__})
        else:
            sizes["dockerVmFilesystem"] = available_kib * 1024
            details["dockerVmMaxMapCount"] = mmap_count
            if needs_elasticsearch:
                self.check_mmap(violations, mmap_count)
        minimum_disk_gib = 24 if self.runtime.get("ACCEPTANCE_IMAGE_TAG") else 40
        self.disk_budget(details, violations, sizes, minimum_disk_gib)

    @staticmethod
    def disk_budget(details, violations, sizes, minimum_disk_gib):
        details["freeDiskBytes"] = sizes
        for directory, free in sizes.items():
            if free < minimum_disk_gib * GIB:
                violations.append({"check": "disk", "path": directory, "available": free, "requiredGiB": minimum_disk_gib})

    @staticmethod
    def check_mmap(violations, value):
        if value < 1048576:
            violations.append({"check": "vm.max_map_count", "minimum": 1048576, "available": value})

    def network_overlap(self, violations):
        planned = [(value["name"], ipaddress.ip_network(value["ipam"]["config"][0]["subnet"]))
                   for value in self.config["networks"].values()]
        if len(planned) != 2 or planned[0][1].overlaps(planned[1][1]):
            violations.append({"check": "projectNetworksOverlap"})
        names = self.docker("network", "ls", "-q", capture=True).stdout.decode().split()
        for network in json.loads(self.docker("network", "inspect", *names, capture=True).stdout):
            for config in network["IPAM"].get("Config") or []:
                if "Subnet" not in config:
                    continue
                existing = ipaddress.ip_network(config["Subnet"])
                for name, candidate in planned:
                    if existing.version == candidate.version and existing.overlaps(candidate) and name != network["Name"]:
                        violations.append({"check": "networkOverlap", "network": name, "existing": network["Name"]})

    def mysql(self, sql):
        return self.compose("exec", "-T", "mysql", "sh", "-ec",
                            'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot -B -N --default-character-set=utf8mb4 bizatlas_v2_xxl_job',
                            data=sql.encode(), capture=True).stdout.decode()

    def es(self, path, method="GET", data=None):
        auth = base64.b64encode(f"elastic:{self.values['ACCEPTANCE_ES_PASSWORD']}".encode()).decode()
        return json.loads(local_http(self.port("elasticsearch"), path, method,
                                    json.dumps(data).encode() if data is not None else None,
                                    {"Authorization": f"Basic {auth}", "Content-Type": "application/json"}))

    def get_index_key(self, name, privileges, names):
        result = self.es("/_security/api_key", "POST", {
            "name": name, "role_descriptors": {"acceptance": {"indices": [{"names": names, "privileges": privileges}]}},
            "expiration": "48h",
        })
        return result["encoded"]

    def prepare_xxl(self):
        tables = set(self.mysql("SHOW TABLES;").splitlines())
        if not tables:
            file = self.assets / "xxl-job.sql"
            if digest(file) != XXL_SHA256:
                raise ValueError("xxl-job.sql 与上游 3.5.0 固定摘要不符")
            schema, marker, _ = file.read_text().partition(XXL_DEFAULT_DATA)
            if not marker:
                raise ValueError("上游 SQL 缺少可独立初始化的表定义")
            # 仅导入已验签的表结构，隔离库不加入供应商示例、默认口令或 Ollama 作业。
            ddl = "\n".join(line for line in schema.splitlines()
                            if not line.startswith(("CREATE DATABASE", "USE ")))
            self.mysql(ddl)
        elif not {"xxl_job_info", "xxl_job_group", "xxl_job_user", "xxl_job_lock"} <= tables:
            raise ValueError("调度库中发现部分初始化内容，请核对恢复件")
        password = hashlib.sha256(self.values["ACCEPTANCE_XXL_ADMIN_PASSWORD"].encode()).hexdigest()
        token = self.values["ACCEPTANCE_XXL_ACCESS_TOKEN"]
        # 该初始化事务只在应用和调度未启动时执行，保留恢复库既有凭据、作业和日志。
        registration = [f"""
START TRANSACTION;
INSERT INTO xxl_job_user(username,password,role,permission)
SELECT 'admin','{password}',1,NULL
WHERE NOT EXISTS (SELECT 1 FROM xxl_job_user WHERE username='admin');
UPDATE xxl_job_user SET password='{password}' WHERE username='admin' AND password='{XXL_FACTORY_PASSWORD_SHA256}';
INSERT INTO xxl_job_lock(lock_name)
SELECT 'schedule_lock' WHERE NOT EXISTS (SELECT 1 FROM xxl_job_lock WHERE lock_name='schedule_lock');
INSERT INTO xxl_job_group(app_name,name,address_type,address_list,access_token,update_time)
SELECT '{XXL_GROUP}','BizAtlas V2',1,'{XXL_ADDRESS}','{token}',NOW()
WHERE NOT EXISTS (SELECT 1 FROM xxl_job_group WHERE app_name='{XXL_GROUP}');
"""]
        for handler, name, route, timeout in XXL_JOBS:
            registration.append(f"""
INSERT INTO xxl_job_info(job_group,name,author,schedule_type,schedule_conf,misfire_strategy,executor_route_strategy,
                         executor_handler,executor_param,executor_block_strategy,executor_timeout,executor_fail_retry_count,
                         glue_type,glue_source,glue_updatetime,trigger_status,add_time,update_time)
SELECT g.id,'{name}','BizAtlas','NONE','','DO_NOTHING','{route}','{handler}','','DISCARD_LATER',{timeout},0,
       'BEAN','',NOW(),0,NOW(),NOW() FROM xxl_job_group g
WHERE g.app_name='{XXL_GROUP}' AND g.address_type=1 AND g.address_list='{XXL_ADDRESS}'
  AND NOT EXISTS (SELECT 1 FROM xxl_job_info j WHERE j.job_group=g.id AND j.executor_handler='{handler}');
""")
        self.mysql("".join(registration) + "COMMIT;")
        names = ",".join(f"'{handler}'" for handler, *_ in XXL_JOBS)
        jobs = self.mysql(f"""
SELECT j.executor_handler,j.id,j.schedule_type,j.trigger_status,j.executor_route_strategy
FROM xxl_job_info j JOIN xxl_job_group g ON g.id=j.job_group
WHERE g.app_name='{XXL_GROUP}' AND g.address_type=1 AND g.address_list='{XXL_ADDRESS}'
  AND j.glue_type='BEAN' AND j.executor_handler IN ({names}) ORDER BY j.executor_handler;
""")
        rows = [line.split("\t") for line in jobs.splitlines()]
        if [row[0] for row in rows] != sorted(job[0] for job in XXL_JOBS):
            raise ValueError("已登记的对账执行器或作业与当前隔离验收范围不符")
        return [{"handler": handler, "id": int(job_id), "schedule": schedule, "active": status == "1", "route": route}
                for handler, job_id, schedule, status, route in rows]

    def prepare_nacos(self):
        password = self.values["ACCEPTANCE_NACOS_ADMIN_PASSWORD"]
        port = self.port("nacos")
        def auth(path, fields, token=None):
            headers = {"Content-Type": "application/x-www-form-urlencoded"}
            if token:
                headers["accessToken"] = token
            return json.loads(local_http(port, path, "POST", urlencode(fields).encode(), headers))
        try:
            auth("/nacos/v3/auth/user/admin", {"password": password})
        except HTTPError as failure:
            if failure.code not in (400, 403):
                raise
        token = auth("/nacos/v3/auth/user/login", {"username": "nacos", "password": password})["accessToken"]
        namespace = "/nacos/v3/admin/core/namespace"
        identity = self.nacos_identity
        lookup = namespace + "?" + urlencode({"namespaceId": identity["namespaceId"]})
        headers = {"accessToken": token}
        try:
            response = json.loads(local_http(port, lookup, headers=headers))
        except HTTPError as failure:
            if failure.code != 404:
                raise
            auth(namespace, identity, token)
            response = json.loads(local_http(port, lookup, headers=headers))
        observed = response.get("data") or {}
        if (response.get("code") != 0 or observed.get("namespace") != identity["namespaceId"]
                or observed.get("namespaceShowName") != identity["namespaceName"]):
            raise ValueError("Nacos 专用 namespace 的实际身份与验收配置不符")

    def prepare_bucket(self):
        # S3 签名绑定实际回环，凭据仅在本进程内存使用。
        host = f"127.0.0.1:{self.port('minio')}"
        path = "/" + self.bucket
        date = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ")
        day = date[:8]
        region, service = "us-east-1", "s3"
        payload = hashlib.sha256(b"").hexdigest()
        signed = "host;x-amz-content-sha256;x-amz-date"
        canonical = f"PUT\n{path}\n\nhost:{host}\nx-amz-content-sha256:{payload}\nx-amz-date:{date}\n\n{signed}\n{payload}"
        scope = f"{day}/{region}/{service}/aws4_request"
        key = ("AWS4" + self.values["ACCEPTANCE_MINIO_SECRET_KEY"]).encode()
        for part in (day, region, service, "aws4_request"):
            key = hmac.digest(key, part.encode(), "sha256")
        message = f"AWS4-HMAC-SHA256\n{date}\n{scope}\n{hashlib.sha256(canonical.encode()).hexdigest()}"
        signature = hmac.new(key, message.encode(), "sha256").hexdigest()
        authorization = (f"AWS4-HMAC-SHA256 Credential={self.values['ACCEPTANCE_MINIO_ACCESS_KEY']}/{scope}, "
                         f"SignedHeaders={signed}, Signature={signature}")
        try:
            local_http(self.port("minio"), path, "PUT", b"", {"x-amz-content-sha256": payload, "x-amz-date": date,
                                                               "Authorization": authorization})
        except HTTPError as failure:
            if failure.code != 409 or b"BucketAlreadyOwnedByYou" not in failure.read(16384):
                raise

    def prepare_projection_indices(self):
        index = self.config["services"]["search"]["environment"]["BIZATLAS_V2_SEARCH_PUBLICATION_INDEX"]
        definitions = {index: "knowledge-publication-index.json",
                       f"{index}-journal": "governance-projection-journal-index.json"}
        for name, mapping in definitions.items():
            definition = json.loads((V2 / "elasticsearch" / mapping).read_text())
            definition["settings"] = {"number_of_shards": 1, "number_of_replicas": 0}
            try:
                current = self.es(f"/{name}/_mapping")
            except HTTPError as failure:
                if failure.code != 404:
                    raise
                created = self.es(f"/{name}", "PUT", definition)
                if not created.get("acknowledged"):
                    raise ValueError(f"隔离索引 {name} 没有收到创建确认")
                current = self.es(f"/{name}/_mapping")
            if current[name]["mappings"] != definition["mappings"]:
                raise ValueError(f"隔离索引 {name} 的映射与仓库契约不符")
        return tuple(definitions)

    def configure(self):
        self.preflight(require_pass=True, services=self.infra)
        self.require_assets()
        active = {name for name, item in self.guarded_services().items() if item["State"]["Running"]}
        if active - set(self.infra):
            raise RuntimeError("配置初始化要求仅启动基础设施，先停止业务容器")
        jobs = self.prepare_xxl()
        self.prepare_bucket()
        self.prepare_nacos()
        for topic in self.topics:
            self.mqadmin("updateTopic", "-c", "BizAtlasAcceptance", "-t", topic, "-r", "4", "-w", "4")
            queues = topic_queues(self.mqadmin("topicRoute", "-t", topic))
            if not queues or any(row["readQueueNums"] != 4 or row["writeQueueNums"] != 4 for row in queues):
                raise ValueError("治理及对账主题未回读预定的四个物理位点")
        projections = self.prepare_projection_indices()
        names = [*self.index_patterns, *projections]
        if "ACCEPTANCE_ES_READ_KEY" not in self.runtime:
            read = self.get_index_key("bizatlas-acceptance-read", ["read", "view_index_metadata"], names)
            write = self.get_index_key("bizatlas-acceptance-projection", ["read", "write"], projections)
            self.save_runtime({"ACCEPTANCE_ES_READ_KEY": read, "ACCEPTANCE_ES_WRITE_KEY": write})
        self.receipt("configure", {"passed": True, "scheduler": True, "schedulerJobs": jobs, "bucket": True, "namespace": True,
                                   "topics": list(self.topics), "projectionIndices": list(projections)})

    def mqadmin(self, command, *options):
        result = self.compose("exec", "-T", "rocketmq", "sh", "-ec", 'exec "$ROCKETMQ_HOME/bin/mqadmin" "$@"', "mqadmin",
                              command, "-n", "rocketmq-nameserver:9876", *options, capture=True)
        return result.stdout.decode()

    def images(self):
        if not self.args.candidate_dir or not self.args.rocketmq_dist:
            raise ValueError("images 需要 --candidate-dir 和 --rocketmq-dist")
        candidate = self.args.candidate_dir.resolve()
        with RUNTIME_STORAGE["lease"](candidate):
            self._build_images(candidate)
            if self.local and not getattr(self, "formal", False):
                # 镜像已经创建并写入回执，清理失败不能触发整轮重复构建。
                try:
                    RUNTIME_STORAGE["completed"](candidate, [artifact(m) for m in BUILD["SERVICES"]])
                except (OSError, ValueError, KeyError, TypeError) as error:
                    print(f"历史验收包未完成清理：{type(error).__name__}", file=sys.stderr)

    def _build_images(self, candidate):
        receipt = json.loads((candidate / "candidate.json").read_text())
        revision = receipt["commit"]
        build_revision = receipt.get("buildCommit", revision)
        if not all(re.fullmatch(r"[0-9a-f]{40}", value) for value in (revision, build_revision)):
            raise ValueError("候选回执缺少 Git 提交")
        self.verify_frozen_assets(receipt)
        jars = receipt["jars"]
        if digest(self.args.rocketmq_dist, "sha512") != ROCKET_SHA512:
            raise ValueError("RocketMQ 发行 ZIP 摘要不匹配")
        smartcn = self.args.smartcn_dist
        if smartcn and digest(smartcn, "sha512") != SMARTCN_SHA512:
            raise ValueError("SmartCN 9.4.8 发布包摘要不匹配")
        for module in BUILD["SERVICES"]:
            path = artifact(module)
            if digest(candidate / path) != jars[path]:
                raise ValueError(f"{module} 的候选制品摘要不匹配")
        info = json.loads(self.docker("info", "--format", "{{json .}}", capture=True).stdout)
        architecture = {"aarch64": "arm64", "arm64": "arm64", "x86_64": "amd64", "amd64": "amd64"}.get(info["Architecture"])
        if info["OSType"] != "linux" or architecture is None:
            raise ValueError("镜像构建需要 Linux 容器引擎上的 amd64 或 arm64")
        platform_name = f"linux/{architecture}"
        if self.local and (sys.platform != "darwin" or architecture != "arm64"):
            raise ValueError("本机制品使用 Apple Silicon 和 Linux/arm64 Docker")
        tools_hash = hashlib.sha256()
        for path in sorted(SUPPORT.iterdir()):
            if path.is_file():
                tools_hash.update(path.name.encode())
                tools_hash.update(path.read_bytes())
        for path in sorted(jars):
            tools_hash.update(jars[path].encode())
        tag = f"{build_revision[:12]}-{tools_hash.hexdigest()[:12]}"
        pulled = self.prepare_dependencies(platform_name)
        built = {}
        with tempfile.TemporaryDirectory(prefix="bizatlas-acceptance-images-") as directory:
            work = Path(directory)
            compile_relay(work)
            shutil.copy(SUPPORT / "launch", work)
            for module in BUILD["SERVICES"]:
                image = f"bizatlas-v2-acceptance/{module}:{tag}"
                jar = jars[artifact(module)]
                if self.args.reuse_dependencies:
                    cached = self.verify_cached_application(image, platform_name, jar)
                    if cached:
                        built[module] = cached
                        continue
                prepared = BUILD["build_image"](module, platform_name, artifact_path=candidate / artifact(module))
                build_options = ["--no-cache"] if self.args.reuse_dependencies else []
                self.docker("build", "--platform", platform_name, "-f", str(SUPPORT / "Dockerfile.application"), "-t", image,
                            "--build-arg", f"BASE_IMAGE={prepared['image']}", *build_options, str(work), timeout=600)
                state = json.loads(self.docker("image", "inspect", image, capture=True).stdout)[0]
                if state["Config"]["Labels"]["io.bizatlas.artifact-sha256"] != jar:
                    raise ValueError(f"{module} 封装后的制品摘要标签不匹配")
                built[module] = {"image": image, "id": state["Id"], "jarSha256": jar}
            rocket_dir = work / "rocketmq"
            rocket_dir.mkdir()
            with ZipFile(self.args.rocketmq_dist) as archive:
                archive.extractall(rocket_dir)
            shutil.move(rocket_dir / "rocketmq-all-5.5.1-bin-release", work / "dist")
            shutil.copy(SUPPORT / "start-rocketmq", work)
            self.docker("build", "--platform", platform_name, "-f", str(SUPPORT / "Dockerfile.rocketmq"),
                        "-t", "bizatlas-v2-acceptance/rocketmq:5.5.1", str(work), timeout=600)
            search = V2 / "elasticsearch"
            search_build = search
            search_options = []
            if smartcn:
                search_build = work / "search-plugin"
                search_build.mkdir()
                search_build.chmod(0o755)
                archive_path = search_build / "analysis-smartcn.zip"
                shutil.copyfile(smartcn, archive_path)
                archive_path.chmod(0o644)
                search_options = ["--build-arg", "SMARTCN_OFFLINE=1"]
            self.docker("build", "--platform", platform_name, "-f", str(search / "Dockerfile"),
                        "-t", "bizatlas-v2-acceptance/elasticsearch:9.4.8-smartcn", *search_options,
                        str(search_build), timeout=900)
        for component, image in (("rocketmq", "bizatlas-v2-acceptance/rocketmq:5.5.1"),
                                 ("elasticsearch", "bizatlas-v2-acceptance/elasticsearch:9.4.8-smartcn")):
            inspected = json.loads(self.docker("image", "inspect", image, capture=True).stdout)[0]
            pulled[image] = {"id": inspected["Id"], "component": component}
        locked = {row["image"]: row["id"] for row in built.values()}
        locked.update({name: row["id"] for name, row in pulled.items()})
        manifest = self.freeze_manifest.with_suffix(".new")
        manifest.write_text(json.dumps(receipt | {"localImageIds": locked}, indent=2) + "\n")
        manifest.replace(self.freeze_manifest)
        self.save_runtime({"ACCEPTANCE_IMAGE_TAG": tag})
        self.receipt("images", {"candidate": revision, "buildCommit": build_revision,
                                "profile": self.args.profile, "platform": platform_name,
                                "imageTag": tag, "applications": built,
                                "dependencies": pulled, "rocketmqBinarySha512": ROCKET_SHA512,
                                "smartcnBinarySha512": SMARTCN_SHA512 if smartcn else None})

    def verify_cached_application(self, image, platform_name, jar):
        """复用当前冻结标签前从镜像实际读取 JAR，拦截只有标签的镜像及残留快照。"""
        try:
            inspected = json.loads(self.docker("image", "inspect", image, capture=True).stdout)[0]
            config = inspected["Config"]
            if (f"{inspected['Os']}/{inspected['Architecture']}" != platform_name or config["User"] != "10001:10001"
                    or config.get("Entrypoint") != ["/opt/bizatlas/acceptance"]
                    or (config.get("Labels") or {}).get("io.bizatlas.artifact-sha256") != jar):
                return None
            content = self.docker("run", "--rm", "--pull", "never", "--network", "none", "--read-only",
                                  "--memory", "64m", "--cpus", "0.5", "--entrypoint", "sha256sum",
                                  inspected["Id"], "/opt/bizatlas/service.jar", capture=True, timeout=30).stdout.decode()
        except (subprocess.SubprocessError, ValueError, KeyError):
            return None
        if content.split()[:1] == [jar]:
            return {"image": image, "id": inspected["Id"], "jarSha256": jar, "verifiedInsideContainer": True}
        return None

    def prepare_dependencies(self, platform_name):
        dependencies = {}
        if self.local:
            try:
                minio = json.loads(self.docker("image", "inspect", LOCAL_MINIO_ID, capture=True).stdout)[0]
            except subprocess.CalledProcessError as failure:
                raise ValueError("本机 Docker 缺少已核验的 MinIO ARM64 制品。请按配置说明导入固定上游镜像") from failure
            if minio["Id"] != LOCAL_MINIO_ID or (minio["Os"], minio["Architecture"]) != ("linux", "arm64"):
                raise ValueError("MinIO 原始 OCI 配置摘要或架构不匹配")
            local_image = self.config["services"]["minio"]["image"]
            self.docker("image", "tag", LOCAL_MINIO_ID, local_image)
            dependencies[local_image] = {"id": LOCAL_MINIO_ID, "platform": "linux/arm64", "source": "verified-cache"}
        managed = {spec["image"]: spec.get("platform", platform_name) for spec in self.config["services"].values()
                   if not spec["image"].startswith("bizatlas-v2-acceptance/")}
        for image, image_platform in sorted(managed.items()):
            if self.local and image_platform != platform_name and image != self.config["services"]["xxl-job"]["image"]:
                raise ValueError("本机 Compose 仅允许已登记的 XXL-JOB Admin 使用 amd64 制品")
            inspected = None
            source = "registry"
            if self.args.reuse_dependencies:
                try:
                    cached = json.loads(self.docker("image", "inspect", image, capture=True).stdout)[0]
                except subprocess.CalledProcessError:
                    pass
                else:
                    if f"{cached['Os']}/{cached['Architecture']}" == image_platform and cached.get("RepoDigests"):
                        inspected, source = cached, "local-cache"
            if inspected is None:
                self.docker("pull", "--platform", image_platform, image, timeout=600)
                inspected = json.loads(self.docker("image", "inspect", image, capture=True).stdout)[0]
            actual_platform = f"{inspected['Os']}/{inspected['Architecture']}"
            if actual_platform != image_platform:
                raise ValueError("依赖镜像架构与候选验收配置不符")
            dependencies[image] = {"id": inspected["Id"], "digests": inspected["RepoDigests"],
                                   "platform": actual_platform, "source": source}
        return dependencies

    def up_infra(self):
        self.preflight(require_pass=True, services=self.infra)
        self.require_assets()
        self.require_images()
        self.compose("up", "-d", "--pull", "never", "--wait", "--wait-timeout", "300", *self.infra, timeout=330)
        self.wait_http("minio", "/minio/health/ready")

    def require_images(self):
        if "ACCEPTANCE_IMAGE_TAG" not in self.runtime or not self.freeze_manifest.is_file():
            raise ValueError("请先生成当前验收项目的镜像")
        manifest = json.loads(self.freeze_manifest.read_text())["localImageIds"]
        images = sorted({service["image"] for service in self.config["services"].values()})
        actual = json.loads(self.docker("image", "inspect", *images, capture=True).stdout)
        if len(images) != len(actual) or any(manifest.get(image) != content["Id"]
                                              for image, content in zip(images, actual)):
            raise ValueError("当前本地镜像与冻结的 OCI 镜像身份不匹配")

    def wait_http(self, service, path, attempts=40, *, budget_seconds=None):
        latest = None
        delay = 2
        deadline = None if budget_seconds is None else time.monotonic() + budget_seconds
        probes = attempts if deadline is None else budget_seconds // delay + 1
        for _ in range(probes):
            timeout = 15
            if deadline is not None:
                timeout = min(timeout, deadline - time.monotonic())
                if timeout <= 0:
                    break
            try:
                return local_http(self.port(service), path, timeout=timeout)
            except (URLError, ConnectionError, TimeoutError) as failure:
                latest = failure
                time.sleep(delay if deadline is None else max(0, min(delay, deadline - time.monotonic())))
        raise RuntimeError(f"{service} 的回环就绪探针失败") from latest

    def up(self):
        self.preflight(require_pass=True)
        self.require_assets()
        self.require_images()
        if not all(key in self.runtime for key in ("ACCEPTANCE_ES_READ_KEY", "ACCEPTANCE_ES_WRITE_KEY")):
            raise ValueError("请先准备目标索引凭据")
        self.start_identity()
        if self.local:
            # 冷启动错开 JVM 和 JDBC 建连峰值，稳态与健康核验仍使用完整必要拓扑。
            replicas = tuple(name for name in SUPPLEMENTS["replicas"] if name in self.config["services"])
            for group in (*LOCAL_START_GROUPS, replicas):
                if group:
                    self.compose("up", "-d", "--pull", "never", "--wait", "--wait-timeout", "300", *group,
                                 timeout=330)
        else:
            self.compose("up", "-d", "--pull", "never", "--wait", "--wait-timeout", "400", timeout=430)
        self.health()

    def start_identity(self):
        # 正式 Admin 具备容器级 HTTP 探针，Compose 等待须覆盖首次渲染和探针间隔。
        budget = self.xxl_ready_seconds + 30 if self.xxl_ready_seconds else 300
        self.compose("up", "-d", "--pull", "never", "--wait", "--wait-timeout", str(budget),
                     "keycloak", "xxl-job", timeout=budget + 30)
        self.require_issuer()
        if self.local:
            # 官方 amd64 Admin 在本机模拟冷启需要等待实际 HTTP，就绪前暂缓执行器注册。
            self.wait_http("xxl-job", "/auth/login", attempts=120, budget_seconds=self.xxl_ready_seconds)

    def require_issuer(self):
        discovery = f"/realms/{self.realm}/.well-known/openid-configuration"
        metadata = json.loads(self.wait_http("keycloak", discovery, budget_seconds=self.issuer_ready_seconds))
        issuer = f"http://127.0.0.1:{self.port('keycloak')}/realms/{self.realm}"
        if metadata.get("issuer") != issuer:
            raise ValueError("浏览器可访问的 Keycloak 发行者回读不匹配")

    def up_authority(self):
        authority = ("authority", "authority-replica") if "replicas" in self.supplements else ("authority",)
        self.preflight(require_pass=True, services=IDENTITY_AND_SCHEDULER + authority)
        self.require_assets()
        self.require_images()
        self.start_identity()
        self.compose("up", "-d", "--pull", "never", "--wait", "--wait-timeout", "300",
                     *authority, timeout=330)

    def stop_writes(self):
        running = self.running_services()
        stopped = sorted(running - set(self.infra))
        if stopped:
            self.compose("stop", "--timeout", "40", *stopped, timeout=120)
        remaining = self.running_services()
        passed = remaining <= set(self.infra)
        self.receipt("stop-writes", {"passed": passed, "project": self.args.project,
                                    "stopped": stopped, "running": sorted(remaining)})
        if not passed:
            raise RuntimeError("验收项目仍有写入或入口进程，暂缓备份")

    def running_services(self):
        return {name for name, item in self.guarded_services().items() if item["State"]["Running"]}

    def up_recovery(self):
        self.preflight(require_pass=True, services=self.infra + RECOVERY)
        self.require_assets()
        self.require_images()
        if not all(key in self.runtime for key in ("ACCEPTANCE_ES_READ_KEY", "ACCEPTANCE_ES_WRITE_KEY")):
            raise ValueError("请先完成恢复项目的基础设施 configure")
        ready = self.running_services()
        expected = set(self.infra) | set(RECOVERY)
        # 原项目封存后只在恢复项目读精确版本和补投影。日常入口与其他写入方继续停止。
        if not set(self.infra) <= ready <= expected:
            raise RuntimeError("恢复启动需要完整基建，且业务运行范围仅限恢复子集")
        self.compose("up", "-d", "--pull", "never", "--wait", "--wait-timeout", "300",
                     "keycloak", timeout=330)
        self.require_issuer()
        self.compose("up", "-d", "--pull", "never", "--wait", "--wait-timeout", "300",
                     *RECOVERY, timeout=330)
        observed = self.running_services()
        passed = observed == expected
        self.receipt("up-recovery", {"passed": passed, "project": self.args.project,
                                     "running": sorted(observed), "expected": sorted(expected)})
        if not passed:
            raise RuntimeError("治理恢复子集实际容器清单与预期不一致")

    def check_http_health(self, service, web_id):
        timeout = self.http_health_timeouts.get(service, 4)
        call = subprocess.run(["docker", "exec", web_id, "wget", "-T", str(timeout),
                               "-q", "-O", "/dev/null", HEALTH_HTTP[service]], timeout=timeout + 4, check=False)
        return call.returncode == 0

    def running_image_matches(self, service, container, approved):
        if approved and container["Image"] == approved:
            return True
        descriptor = container.get("ImageManifestDescriptor") or {}
        if not self.local or not approved or not descriptor.get("digest"):
            return False
        # 本机 Docker 对 OCI 索引返回索引摘要，容器记录实际选中的平台清单。
        # 用冻结的不可变索引解析预期平台，避免用可移动的标签或容器标签判断。
        platform = service.get("platform", "linux/arm64")
        try:
            result = self.docker("image", "inspect", "--platform", platform, approved, capture=True, quiet_errors=True)
        except subprocess.CalledProcessError:
            return False
        selected = json.loads(result.stdout)[0].get("Descriptor") or {}
        return descriptor["digest"] == selected.get("digest")

    def health(self):
        self.require_assets()
        self.require_images()
        containers = self.guarded_services()
        manifest = json.loads(self.freeze_manifest.read_text())
        approved = manifest["localImageIds"]
        rendered = self.compose("config", "--hash", "*", capture=True).stdout.decode()
        config_hashes = dict(line.split() for line in rendered.splitlines() if line.strip())
        if config_hashes.keys() != self.config["services"].keys():
            raise ValueError("服务配置摘要与冻结拓扑清单不一致")
        checks = {}
        for name, service in self.config["services"].items():
            item = containers.get(name)
            if not item or not item["State"]["Running"] or item["State"]["OOMKilled"]:
                checks[name] = "unavailable"
            elif not self.running_image_matches(service, item, approved.get(service["image"])):
                checks[name] = "image-drift"
            elif item["Config"]["Labels"].get("com.docker.compose.config-hash") != config_hashes[name]:
                checks[name] = "config-drift"
            elif name in HEALTH_HTTP:
                ready = "web" in containers and self.check_http_health(name, containers["web"]["Id"])
                checks[name] = "healthy" if ready else "failed"
            else:
                checks[name] = item["State"].get("Health", {}).get("Status", "unverified")
        passed = all(result == "healthy" for result in checks.values())
        details = {"passed": passed, "project": self.args.project, "profile": self.args.profile,
                   "scope": "mac-docker" if self.local else "linux-host", "candidate": manifest["commit"],
                   "requiredServices": sorted(LOCAL_REQUIRED if self.local else checks),
                   "supplements": sorted(self.supplements), "fullScope": True, "services": checks,
                   "composeConfigHashesVerified": all(status != "config-drift" for status in checks.values())}
        if not passed:
            self.receipt("health", details)
            raise RuntimeError("全服务健康检查未通过，请核对 health 回执")
        ids = {name: item["Id"] for name, item in containers.items()}
        topology = normalize_roles(ids)
        self.receipt("topology-containers", topology)
        path = self.private / "topology.json"
        temporary = path.with_suffix(".new")
        temporary.write_text(json.dumps(topology, indent=2) + "\n")
        temporary.replace(path)
        details["topologySha256"] = digest(path)
        self.receipt("health", details)

    def seed_projections(self):
        self.preflight(require_pass=True, services=("graph", "resource"))
        self.require_assets()
        self.require_images()
        for role, command in (
                ("graph", ["load", "/run/bizatlas/graph.json"]),
                ("resource", ["import-manifest", "/run/bizatlas/media/manifest.json",
                              self.values["ACCEPTANCE_MEDIA_SHA256"], "/run/bizatlas/media/objects"])):
            # 在线服务启动前，通过同一镜像内的固定回环映射导入初始投影。
            self.compose("run", "--no-deps", "--rm", role, *command, timeout=300)


def artifact(module):
    name = "bizatlas-gateway" if module == "gateway" else module
    return f"v2/{module}/target/{name}-2.0.0-SNAPSHOT.jar"


def compile_relay(work):
    classes = work / "classes"
    classes.mkdir()
    manifest = work / "relay.mf"
    manifest.write_text("Premain-Class: RehearsalRelay\n")
    execute(["javac", "--release", "21", "-d", str(classes), str(SUPPORT / "RehearsalRelay.java")])
    execute(["jar", "--create", "--file", str(work / "acceptance-relay.jar"), "--manifest", str(manifest),
             "-C", str(classes), "."])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--env-file", type=Path, required=True)
    parser.add_argument("--project", required=True)
    parser.add_argument("--profile", choices=("enterprise", "local"), default="enterprise")
    parser.add_argument("--supplement", action="append", choices=SUPPLEMENTS, default=[],
                        help="本机窗口可额外启用的分组")
    parser.add_argument("--evidence-dir", type=Path, required=True)
    parser.add_argument("--candidate-dir", type=Path)
    parser.add_argument("--rocketmq-dist", type=Path)
    parser.add_argument("--smartcn-dist", type=Path, help="已核对的 SmartCN 9.4.8 官方 ZIP")
    parser.add_argument("--reuse-dependencies", action="store_true",
                        help="复用已核对的本地依赖镜像和同一候选的应用镜像")
    parser.add_argument("action", choices=("plan", "preflight", "images", "up-infra", "configure", "seed-projections",
                                           "up-authority", "up-recovery", "up", "health", "stop-writes", "stop"))
    args = parser.parse_args()
    if args.supplement and args.profile != "local":
        parser.error("--supplement 仅用于本机验收")
    if args.reuse_dependencies and (args.profile != "local" or args.action != "images"):
        parser.error("--reuse-dependencies 仅用于本机构建镜像")
    if args.smartcn_dist and args.action != "images":
        parser.error("--smartcn-dist 仅用于构建镜像")
    os.umask(0o077)
    for name in tuple(os.environ):
        if name.startswith(("ACCEPTANCE_", "COMPOSE_")):
            os.environ.pop(name)
    try:
        window = Window(args)
        with (window.private / f"{args.project}.lock").open("a") as lock:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
            window.load()
            if args.action in ("plan", "preflight"):
                return 0 if window.preflight(static=args.action == "plan") else 1
            if args.action == "stop":
                window.guarded_services()
                window.compose("stop", timeout=90)
            else:
                getattr(window, args.action.replace("-", "_"))()
    except (OSError, RuntimeError, ValueError, KeyError, subprocess.SubprocessError, URLError) as failure:
        if isinstance(failure, subprocess.CalledProcessError):
            print(f"验收命令失败，退出码 {failure.returncode}", file=sys.stderr)
        else:
            print(str(failure), file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
