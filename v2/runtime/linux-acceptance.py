"""准备、预检及运行 BizAtlas V2 独立 Linux 验收拓扑。"""

import argparse
import base64
import fcntl
import hashlib
import hmac
import io
import ipaddress
import json
import os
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
SAMPLE = runpy.run_path(str(V2 / "scripts" / "sample-runtime-topology.py"))
BUILD = runpy.run_path(str(V2 / "scripts" / "build-runtime-image.py"))
ROCKET_SHA512 = "21555d9bd79792ac89f246566f19f58e300784c59b96289fd0c74db14787861081fb60ebb95cf541bf20a3e508bf3b70feb9596ea3ba6dc5dc88fa6081f00577"
XXL_SHA256 = "0ab12dbda74de586dd71a044f52136ae17ebfcde82ee8e5693a689a34f56b600"
PROJECT = re.compile(r"bizatlas-v2-acceptance(?:-[a-z0-9]{1,18})?")
HEX = re.compile(r"[0-9a-f]{64}")
SECRET = re.compile(r"[A-Za-z0-9_-]{24,128}")
TOPICS = ("bizatlas_v2_knowledge_governance_acceptance", "bizatlas_v2_reference_reconciliation_acceptance")
INFRA = ("mysql", "redis", "elasticsearch", "neo4j", "rocketmq-nameserver", "rocketmq", "minio",
         "nacos", "otel", "prometheus", "loki", "tempo", "grafana")
RECOVERY = ("keycloak", "authority", "catalog", "search", "graph", "resource")
HEALTH_HTTP = {
    "keycloak": "http://keycloak:9000/health/ready",
    "xxl-job": "http://xxl-job:8080/xxl-job-admin/toLogin",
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


def execute(args, *, data=None, capture=False, timeout=60):
    return subprocess.run(args, input=data, stdout=subprocess.PIPE if capture else None,
                          check=True, timeout=timeout)


def digest(path, algorithm="sha256"):
    with path.open("rb") as source:
        return hashlib.file_digest(source, algorithm).hexdigest()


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


def local_http(port, path, method="GET", data=None, headers=None):
    request = Request(f"http://127.0.0.1:{port}{path}", data=data, headers=headers or {}, method=method)
    with HTTP.open(request, timeout=15) as reply:
        return reply.read(1024 * 1024)


def normalize_roles(services):
    roles = {}
    for name, identity in services.items():
        role = ROLE_ALIASES.get(name, name)
        roles.setdefault(role, []).append(identity)
    return roles


def compose_budget(config):
    for service in config["services"].values():
        if any(name in ("DEEPSEEK_API_KEY", "DASHSCOPE_API_KEY") for name in service.get("environment", {})):
            raise ValueError("独立验收配置意外包含外部模型凭据")
    return SAMPLE["compose_plan"](io.StringIO(json.dumps(config)))


class Window:
    def __init__(self, args):
        self.args = args
        self.values = env_values(args.env_file)
        if not PROJECT.fullmatch(args.project):
            raise ValueError("项目名须为 bizatlas-v2-acceptance 或其专用后缀")
        if any(key in ("ACCEPTANCE_IMAGE_TAG", "ACCEPTANCE_ES_READ_KEY", "ACCEPTANCE_ES_WRITE_KEY")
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
        cmd = ["docker", "compose", "--project-name", self.args.project, "--file", str(COMPOSE_FILE),
               "--env-file", str(self.args.env_file.resolve()), "--env-file", str(self.generated), *args]
        return execute(cmd, **options)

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
            if files != [str(COMPOSE_FILE)] or role not in self.config["services"] or role in found:
                raise RuntimeError("同名项目含未登记容器，停止执行")
            found[role] = item
        return found

    def save_runtime(self, updates):
        self.runtime.update(updates)
        temporary = self.generated.with_suffix(".new")
        with temporary.open("w") as output:
            output.write("".join(f"{key}={value}\n" for key, value in sorted(self.runtime.items())))
        temporary.replace(self.generated)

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
        if realm.get("realm") != "bizatlas-v2" or len(eligible) != 1 or (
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
        files.append((COMPOSE_FILE, snapshots["v2/runtime/compose.acceptance.yaml"]))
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

    def preflight(self, *, static=False, require_pass=False):
        planned, budget, violations = compose_budget(self.config)
        for name, network in self.config["networks"].items():
            if name != "access" and not network.get("internal"):
                violations.append({"check": "privateEgress", "network": name})
        used = set()
        oidc_port = self.port("keycloak")
        if oidc_port in (3306, 18811, 18812, 18813, 18814, 18818, 18820, 18822, 18824, 18825,
                         18832, 19000, 19283, 17687, 19876, 19885, 28811, 28825, 29886):
            violations.append({"check": "oidcRelayPort", "port": oidc_port})
        for name, service in self.config["services"].items():
            for port in service.get("ports", []):
                published = int(port["published"])
                if published in used or not 1024 <= published <= 65_535 or published == 15173:
                    violations.append({"check": "invalidHostPort", "service": name, "port": published})
                used.add(published)
        details = {"compose": planned, "candidateMemoryLimitBytes": budget, "scope": "compose-plan" if static else "linux-host"}
        if not static:
            try:
                self.host_budget(details, violations, budget, used)
            except (OSError, subprocess.SubprocessError) as failure:
                violations.append({"check": "dockerPreflightUnavailable", "errorType": type(failure).__name__})
        details.update(passed=not violations, violations=violations)
        self.receipt("static" if static else "preflight", details)
        if require_pass and violations:
            raise RuntimeError("验收预检未通过，未启动目标拓扑")
        return not violations

    def host_budget(self, details, violations, budget, ports):
        info = json.loads(self.docker("info", "--format", "{{json .}}", capture=True, timeout=20).stdout)
        reserve = 1792 * 1024 ** 2
        memory = info["MemTotal"]
        cpu = min(info["NCPU"], len(os.sched_getaffinity(0))) if hasattr(os, "sched_getaffinity") else info["NCPU"]
        details.update(dockerMemoryBytes=memory, dockerCpus=cpu, reserveBytes=reserve)
        minimum = budget + reserve
        if minimum > memory:
            violations.append({"check": "dockerMemoryLowerBound", "shortfallBytes": minimum - memory})
        if cpu < 8:
            violations.append({"check": "dockerCpus", "required": 8, "available": cpu})
        if sys.platform != "linux":
            violations.append({"check": "hostOS", "required": "linux"})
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
        context = self.docker("context", "show", capture=True).stdout.decode().strip()
        endpoint = self.docker("context", "inspect", context, "--format", "{{.Endpoints.docker.Host}}",
                               capture=True).stdout.decode().strip()
        if info["OSType"] != "linux" or not os.environ.get("DOCKER_HOST", endpoint).startswith("unix://"):
            violations.append({"check": "localDockerSocket"})
        docker_disk = Path(info["DockerRootDir"])
        sizes = {}
        for directory in (docker_disk, self.private):
            try:
                sizes[str(directory)] = shutil.disk_usage(directory).free
            except PermissionError:
                violations.append({"check": "dockerStorageNotReadable", "path": str(directory)})
        details["freeDiskBytes"] = sizes
        # 初始窗口预留 100 GiB。镜像建成后仍保留 60 GiB 给混合、对象副本和灾备输出。
        minimum_disk_gib = 60 if self.runtime.get("ACCEPTANCE_IMAGE_TAG") else 100
        for directory, free in sizes.items():
            if free < minimum_disk_gib * 1024 ** 3:
                violations.append({"check": "disk", "path": directory, "available": free, "requiredGiB": minimum_disk_gib})
        if not Path("/proc/sys/vm/max_map_count").exists() or int(Path("/proc/sys/vm/max_map_count").read_text()) < 1048576:
            violations.append({"check": "vm.max_map_count", "minimum": 1048576})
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
                            'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot -B -N bizatlas_v2_xxl_job',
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
        tables = self.mysql("SHOW TABLES;").splitlines()
        if not tables:
            file = self.assets / "xxl-job.sql"
            if digest(file) != XXL_SHA256:
                raise ValueError("xxl-job.sql 与上游 3.5.0 固定摘要不符")
            ddl = "\n".join(line for line in file.read_text().splitlines()
                            if not line.startswith(("CREATE DATABASE", "USE ")))
            self.mysql(ddl)
        elif "xxl_job_info" not in tables or "xxl_job_group" not in tables:
            raise ValueError("调度库中发现部分初始化内容，请核对恢复件")
        elif self.mysql("SELECT 1 FROM xxl_job_group WHERE app_name='bizatlas-v2-projection-reconciliation' "
                        "AND address_type=1 AND address_list='http://projection-reconciliation:29886/';").strip() == "1":
            # 灾备回灌的调度配置已保留同名服务发现路径，保持原审批及后台用户历史。
            return
        password = hashlib.sha256(self.values["ACCEPTANCE_XXL_ADMIN_PASSWORD"].encode()).hexdigest()
        token = self.values["ACCEPTANCE_XXL_ACCESS_TOKEN"]
        self.mysql(f"""
UPDATE xxl_job_user SET password='{password}' WHERE username='admin';
INSERT INTO xxl_job_group(app_name,name,address_type,address_list,access_token,update_time)
SELECT 'bizatlas-v2-projection-reconciliation','BizAtlas V2',1,'http://projection-reconciliation:29886/','{token}',now()
WHERE NOT EXISTS (SELECT 1 FROM xxl_job_group WHERE app_name='bizatlas-v2-projection-reconciliation');
""")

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
        response = auth("/nacos/v3/admin/core/namespace",
                        {"namespaceId": "bizatlas-v2-acceptance", "namespaceName": "BizAtlas V2 Acceptance"}, token)
        if response.get("code") != 0 and "exist" not in str(response.get("message", "")).lower():
            raise ValueError("Nacos 专用 namespace 初始化未收到确认")

    def prepare_bucket(self):
        # S3 签名绑定实际回环，凭据仅在本进程内存使用。
        host = f"127.0.0.1:{self.port('minio')}"
        path = "/bizatlas-v2-acceptance"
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
        self.preflight(require_pass=True)
        self.require_assets()
        active = {name for name, item in self.guarded_services().items() if item["State"]["Running"]}
        if active - set(INFRA):
            raise RuntimeError("配置初始化要求仅启动基础设施，先停止业务容器")
        self.prepare_xxl()
        self.prepare_bucket()
        self.prepare_nacos()
        for topic in TOPICS:
            self.mqadmin("updateTopic", "-c", "BizAtlasAcceptance", "-t", topic, "-r", "4", "-w", "4")
            raw = self.mqadmin("topicRoute", "-t", topic)
            route, _end = json.JSONDecoder().raw_decode(raw[raw.index("{"):])
            if not any(row["readQueueNums"] == row["writeQueueNums"] == 4 for row in route["queueDatas"]):
                raise ValueError("治理及对账主题未回读预定的四个物理位点")
        projections = self.prepare_projection_indices()
        names = ["bizatlas-v2-reference-sandbox-acceptance-r*", "bizatlas-v2-acceptance-reference-r*", *projections]
        if "ACCEPTANCE_ES_READ_KEY" not in self.runtime:
            read = self.get_index_key("bizatlas-acceptance-read", ["read", "view_index_metadata"], names)
            write = self.get_index_key("bizatlas-acceptance-projection", ["read", "write"], projections)
            self.save_runtime({"ACCEPTANCE_ES_READ_KEY": read, "ACCEPTANCE_ES_WRITE_KEY": write})
        self.receipt("configure", {"passed": True, "scheduler": True, "bucket": True, "namespace": True,
                                   "topics": list(TOPICS), "projectionIndices": list(projections)})

    def mqadmin(self, command, *options):
        result = self.compose("exec", "-T", "rocketmq", "sh", "-ec", 'exec "$ROCKETMQ_HOME/bin/mqadmin" "$@"', "mqadmin",
                              command, "-n", "rocketmq-nameserver:9876", *options, capture=True)
        return result.stdout.decode()

    def images(self):
        if not self.args.candidate_dir or not self.args.rocketmq_dist:
            raise ValueError("images 需要 --candidate-dir 和 --rocketmq-dist")
        candidate = self.args.candidate_dir.resolve()
        receipt = json.loads((candidate / "candidate.json").read_text())
        revision = receipt["commit"]
        if not re.fullmatch(r"[0-9a-f]{40}", revision):
            raise ValueError("候选回执缺少 Git 提交")
        self.verify_frozen_assets(receipt)
        jars = receipt["jars"]
        if digest(self.args.rocketmq_dist, "sha512") != ROCKET_SHA512:
            raise ValueError("RocketMQ 发行 ZIP 摘要不匹配")
        for module in BUILD["SERVICES"]:
            path = artifact(module)
            if digest(candidate / path) != jars[path]:
                raise ValueError(f"{module} 的候选制品摘要不匹配")
        info = json.loads(self.docker("info", "--format", "{{json .}}", capture=True).stdout)
        architecture = {"aarch64": "arm64", "arm64": "arm64", "x86_64": "amd64", "amd64": "amd64"}.get(info["Architecture"])
        if info["OSType"] != "linux" or architecture is None:
            raise ValueError("镜像构建需要 Linux 容器引擎上的 amd64 或 arm64")
        platform = f"linux/{architecture}"
        tools_hash = hashlib.sha256()
        for path in sorted(SUPPORT.iterdir()):
            if path.is_file():
                tools_hash.update(path.name.encode())
                tools_hash.update(path.read_bytes())
        for path in sorted(jars):
            tools_hash.update(jars[path].encode())
        tag = f"{revision[:12]}-{tools_hash.hexdigest()[:12]}"
        built = {}
        with tempfile.TemporaryDirectory(prefix="bizatlas-acceptance-images-") as directory:
            work = Path(directory)
            compile_relay(work)
            shutil.copy(SUPPORT / "launch", work)
            for module in BUILD["SERVICES"]:
                prepared = BUILD["build_image"](module, platform, artifact_path=candidate / artifact(module))
                image = f"bizatlas-v2-acceptance/{module}:{tag}"
                self.docker("build", "--platform", platform, "-f", str(SUPPORT / "Dockerfile.application"), "-t", image,
                            "--build-arg", f"BASE_IMAGE={prepared['image']}", str(work), timeout=600)
                state = json.loads(self.docker("image", "inspect", image, capture=True).stdout)[0]
                if state["Config"]["Labels"]["io.bizatlas.artifact-sha256"] != jars[artifact(module)]:
                    raise ValueError(f"{module} 封装后的制品摘要标签不匹配")
                built[module] = {"image": image, "id": state["Id"], "jarSha256": jars[artifact(module)]}
            rocket_dir = work / "rocketmq"
            rocket_dir.mkdir()
            with ZipFile(self.args.rocketmq_dist) as archive:
                archive.extractall(rocket_dir)
            shutil.move(rocket_dir / "rocketmq-all-5.5.1-bin-release", work / "dist")
            shutil.copy(SUPPORT / "start-rocketmq", work)
            self.docker("build", "--platform", platform, "-f", str(SUPPORT / "Dockerfile.rocketmq"),
                        "-t", "bizatlas-v2-acceptance/rocketmq:5.5.1", str(work), timeout=600)
        self.docker("build", "--platform", platform, "-t", "bizatlas-v2-acceptance/elasticsearch:9.4.8-smartcn",
                    str(V2 / "elasticsearch"), timeout=900)
        pulled = {}
        for image in sorted({spec["image"] for spec in self.config["services"].values()
                             if not spec["image"].startswith("bizatlas-v2-acceptance/")}):
            self.docker("pull", "--platform", platform, image, timeout=600)
            inspected = json.loads(self.docker("image", "inspect", image, capture=True).stdout)[0]
            pulled[image] = {"id": inspected["Id"], "digests": inspected["RepoDigests"]}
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
        self.receipt("images", {"candidate": revision, "platform": platform, "imageTag": tag, "applications": built,
                                "dependencies": pulled, "rocketmqBinarySha512": ROCKET_SHA512})

    def up_infra(self):
        self.preflight(require_pass=True)
        self.require_assets()
        self.require_images()
        self.compose("up", "-d", "--pull", "never", "--wait", "--wait-timeout", "300", *INFRA, timeout=330)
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

    def wait_http(self, service, path):
        latest = None
        for _ in range(40):
            try:
                return local_http(self.port(service), path)
            except (URLError, TimeoutError) as failure:
                latest = failure
                time.sleep(2)
        raise RuntimeError(f"{service} 的回环就绪探针失败") from latest

    def up(self):
        self.preflight(require_pass=True)
        self.require_assets()
        self.require_images()
        if not all(key in self.runtime for key in ("ACCEPTANCE_ES_READ_KEY", "ACCEPTANCE_ES_WRITE_KEY")):
            raise ValueError("请先准备目标索引凭据")
        self.start_identity()
        self.compose("up", "-d", "--pull", "never", "--wait", "--wait-timeout", "400", timeout=430)
        self.health()

    def start_identity(self):
        self.compose("up", "-d", "--pull", "never", "--wait", "--wait-timeout", "300", "keycloak", "xxl-job", timeout=330)
        self.require_issuer()

    def require_issuer(self):
        metadata = json.loads(self.wait_http("keycloak", "/realms/bizatlas-v2/.well-known/openid-configuration"))
        issuer = f"http://127.0.0.1:{self.port('keycloak')}/realms/bizatlas-v2"
        if metadata.get("issuer") != issuer:
            raise ValueError("浏览器可访问的 Keycloak 发行者回读不匹配")

    def up_authority(self):
        self.preflight(require_pass=True)
        self.require_assets()
        self.require_images()
        self.start_identity()
        self.compose("up", "-d", "--pull", "never", "--wait", "--wait-timeout", "300",
                     "authority", "authority-replica", timeout=330)

    def stop_writes(self):
        running = self.running_services()
        stopped = sorted(running - set(INFRA))
        if stopped:
            self.compose("stop", "--timeout", "40", *stopped, timeout=120)
        remaining = self.running_services()
        passed = remaining <= set(INFRA)
        self.receipt("stop-writes", {"passed": passed, "project": self.args.project,
                                    "stopped": stopped, "running": sorted(remaining)})
        if not passed:
            raise RuntimeError("验收项目仍有写入或入口进程，暂缓备份")

    def running_services(self):
        return {name for name, item in self.guarded_services().items() if item["State"]["Running"]}

    def up_recovery(self):
        self.preflight(require_pass=True)
        self.require_assets()
        self.require_images()
        if not all(key in self.runtime for key in ("ACCEPTANCE_ES_READ_KEY", "ACCEPTANCE_ES_WRITE_KEY")):
            raise ValueError("请先完成恢复项目的基础设施 configure")
        ready = self.running_services()
        expected = set(INFRA) | set(RECOVERY)
        # 原项目封存后只在恢复项目读精确版本和补投影。日常入口与其他写入方继续停止。
        if not set(INFRA) <= ready <= expected:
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

    def health(self):
        self.require_assets()
        self.require_images()
        containers = self.guarded_services()
        approved = json.loads(self.freeze_manifest.read_text())["localImageIds"]
        checks = {}
        for name, service in self.config["services"].items():
            item = containers.get(name)
            if not item or not item["State"]["Running"] or item["State"]["OOMKilled"]:
                checks[name] = "unavailable"
            elif item["Image"] != approved.get(service["image"]):
                checks[name] = "image-drift"
            elif name in HEALTH_HTTP:
                call = subprocess.run(["docker", "exec", containers["web"]["Id"], "wget", "-T", "4",
                                       "-q", "-O", "/dev/null", HEALTH_HTTP[name]], timeout=8, check=False) if "web" in containers else None
                checks[name] = "healthy" if call and call.returncode == 0 else "failed"
            else:
                checks[name] = item["State"].get("Health", {}).get("Status", "unverified")
        passed = all(result == "healthy" for result in checks.values())
        self.receipt("health", {"passed": passed, "project": self.args.project, "services": checks})
        if not passed:
            raise RuntimeError("全服务健康检查未通过，请核对 health 回执")
        ids = {name: item["Id"] for name, item in containers.items()}
        topology = normalize_roles(ids)
        self.receipt("topology-containers", topology)
        path = self.private / "topology.json"
        temporary = path.with_suffix(".new")
        temporary.write_text(json.dumps(topology, indent=2) + "\n")
        temporary.replace(path)

    def seed_projections(self):
        self.preflight(require_pass=True)
        self.require_assets()
        self.require_images()
        for role, command in (
                ("graph", ["load", "/run/bizatlas/graph.json"]),
                ("resource", ["import-manifest", "/run/bizatlas/media/manifest.json",
                              self.values["ACCEPTANCE_MEDIA_SHA256"], "/run/bizatlas/media"])):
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
    parser.add_argument("--evidence-dir", type=Path, required=True)
    parser.add_argument("--candidate-dir", type=Path)
    parser.add_argument("--rocketmq-dist", type=Path)
    parser.add_argument("action", choices=("plan", "preflight", "images", "up-infra", "configure", "seed-projections",
                                           "up-authority", "up-recovery", "up", "health", "stop-writes", "stop"))
    args = parser.parse_args()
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
