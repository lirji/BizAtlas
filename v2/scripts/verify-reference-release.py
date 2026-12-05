"""Verify the live projections for one frozen BizAtlas reference release."""

import argparse
import base64
from hashlib import sha256
import json
import os
from pathlib import Path
import re
import runpy
import subprocess
import sys
from uuid import uuid4
from urllib.parse import urlsplit
from urllib.request import HTTPRedirectHandler, ProxyHandler, Request, build_opener


ROOT = Path(__file__).resolve().parents[1]
MAX_ASSET_BYTES = 8 * 1024 * 1024
SHA256 = re.compile(r"[a-f0-9]{64}")
KNOWLEDGE_ID = re.compile(r"[a-z][a-z0-9-]*(?:\.[a-z][a-z0-9-]*)+")
ASSET_ID = re.compile(r"[a-z][a-z0-9-]{1,60}-v[1-9][0-9]{0,3}")
ACCEPTANCE_PROJECT = re.compile(r"bizatlas-v2-acceptance(?:-[a-z0-9]+)*")
DAILY_PROJECT = re.compile(r"bizatlas-v2-(?:formal|cutover-[a-z0-9]{1,18})")
DAILY_REALM = "bizatlas-v2-daily"
DAILY_SCOPE = "knowledge.projection.rebuild"
DAILY_CLIENT = "bizatlas-v2-reference-rebuild"
DAILY_NAMESPACE = "daily"
DAILY_RELEASE = 81
MOUNTED_INPUT = {"projection-reconciliation": "/run/bizatlas/catalog.json", "graph": "/run/bizatlas/graph.json",
                 "resource": "/run/bizatlas/media/manifest.json"}


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


def require(condition, message):
    if not condition:
        raise ValueError(message)


def read_document(path):
    with path.open("rb") as stream:
        raw = stream.read(MAX_ASSET_BYTES + 1)
    require(len(raw) <= MAX_ASSET_BYTES, "对账来源文件超出读取预算")
    return json.loads(raw), sha256(raw).hexdigest()


def projection_receipt(output):
    # 驱动可能在命令回执之前输出启动日志。只接受唯一一条完整 JSON 回执。
    records = [line for line in output.splitlines() if line.lstrip().startswith(b"{")]
    require(len(records) == 1, "投影命令没有输出唯一的 JSON 回执")
    return json.loads(records[0])


def projection(module, action, path):
    java_home = os.environ.get("JAVA_HOME")
    java = str(Path(java_home) / "bin/java") if java_home else "java"
    jar = ROOT / module / "target" / f"{module}-2.0.0-SNAPSHOT.jar"
    require(jar.is_file(), f"缺少 {module} 制品")
    response = subprocess.run([java, "-jar", str(jar), action, str(path.resolve())],
                              check=False, capture_output=True, timeout=25)
    require(response.returncode == 0, f"{module} 无法读取实际投影")
    return projection_receipt(response.stdout)


def docker(*args, timeout=25):
    response = subprocess.run(["docker", *args], check=False, capture_output=True, timeout=timeout)
    require(response.returncode == 0, f"隔离 Docker {args[0]} 操作失败")
    return response.stdout


class ReferenceProject:
    """从本机实际运行容器确认项目归属、部署标记及已发布入口。"""

    def __init__(self, name, *, daily=False):
        pattern = DAILY_PROJECT if daily else ACCEPTANCE_PROJECT
        require(pattern.fullmatch(name), "只允许登记的 BizAtlas 日常或独立验收项目")
        context = docker("context", "show").decode().strip()
        host = json.loads(docker("context", "inspect", context))[0]["Endpoints"]["docker"]["Host"]
        require(host.startswith("unix://") and os.environ.get("DOCKER_HOST", host).startswith("unix://"),
                "只允许本机 Docker Unix socket")
        self.name = name
        self.instances = self.running()
        if daily:
            mode = self.service("mysql")["Config"]["Labels"].get("io.bizatlas.v2.runtime")
            require(mode == ("formal" if name == "bizatlas-v2-formal" else "rehearsal"),
                    "日常 MySQL 缺少匹配的正式运行器标记")

    def running(self):
        ids = docker("ps", "-q", "--filter", f"label=com.docker.compose.project={self.name}").splitlines()
        require(ids, "登记的 BizAtlas 项目未运行")
        return json.loads(docker("inspect", *(item.decode() for item in ids)))

    def service(self, service):
        matches = [item for item in self.instances
                   if item["Config"]["Labels"].get("com.docker.compose.service") == service
                   and item["Config"]["Labels"].get("com.docker.compose.project") == self.name
                   and item["State"]["Running"]]
        require(len(matches) == 1 and not matches[0]["HostConfig"]["Privileged"], f"找不到专用容器 {service}")
        return matches[0]

    def check_port(self, service, origin, container_port=None):
        endpoint = urlsplit(origin)
        port = endpoint.port
        require(port and port != 15173 and origin == f"http://127.0.0.1:{port}", "需要项目内部服务的回环端口")
        published = self.service(service)["NetworkSettings"]["Ports"]
        bindings = [binding for key, values in published.items() if container_port is None or key == container_port
                    for binding in (values or ())]
        require(any(binding["HostIp"] == "127.0.0.1" and int(binding["HostPort"]) == port for binding in bindings),
                f"回环入口未绑定到项目容器 {service}")

    def installed_issuer(self, service, keycloak):
        self.check_port("keycloak", keycloak, "8080/tcp")
        issuer = keycloak + "/realms/" + DAILY_REALM
        require(self.environment(service, "BIZATLAS_V2_ISSUER") == issuer, "实际服务发行者与目标 Keycloak 不一致")
        return issuer

    def environment(self, service, name):
        return docker("exec", self.service(service)["Id"], "printenv", name).decode().strip()

    def require_rebuild_window(self, elasticsearch, authority=None):
        self.instances = self.running()
        self.check_port("elasticsearch", elasticsearch, "9200/tcp")
        if authority:
            self.check_port("authority", authority, "18814/tcp")
        require(self.environment("authority", "BIZATLAS_V2_AUTHORITY_DB_USER") == "authority_read"
                and self.environment("authority", "BIZATLAS_V2_AUTHORITY_GOVERNANCE_ENABLED") == "false"
                and self.environment("authority", "BIZATLAS_V2_GOVERNANCE_RELAY_CONTINUOUS") == "false",
                "重建日常基线需要 Authority 受控只读且出箱停发")

    def verify_catalog_source(self, snapshot_sha):
        output = docker("exec", self.service("catalog")["Id"], "sha256sum", MOUNTED_INPUT["projection-reconciliation"])
        require(output.decode().split()[0] == snapshot_sha, "目录输入摘要与目标冻结制品不符")


class AcceptanceProjections(ReferenceProject):
    """复用目标项目的在线制品、存储凭据和冻结输入验证原始投影。"""

    def __init__(self, name, gateway, *, daily=False):
        super().__init__(name, daily=daily)
        self.containers = {service: self.service(service)["Id"] for service in MOUNTED_INPUT}
        self.check_port("gateway", gateway, "28811/tcp" if daily else None)

    def baseline_token(self, path):
        require(path.is_file() and not path.is_symlink(), "验收身份配置需为本机普通文件")
        governance = runpy.run_path(str(ROOT / "scripts" / "verify-rehearsal-governance.py"))
        config = governance["load_config"](path)
        issuer = config["issuer"].split("/realms/", 1)[0]
        self.check_port("keycloak", issuer, "8080/tcp")
        return governance["login"](config, "baseline")

    def invoke(self, service, action, *arguments):
        container = self.containers[service]
        # 对账命令与在线服务使用同一容器配额，限制额外的诊断 JVM。
        return projection_receipt(docker("exec", container, "java", "-Xmx96m", "-XX:ActiveProcessorCount=1",
                                         "-jar", "/opt/bizatlas/service.jar", action,
                                         MOUNTED_INPUT[service], *arguments, timeout=180))

    def projection(self, service, action, digest):
        output = docker("exec", self.containers[service], "sha256sum", MOUNTED_INPUT[service]).decode()
        require(output.split()[0] == digest, f"挂载的 {service} 快照摘要不符")
        return self.invoke(service, action)

    def resources(self, digest, destination, assets, byte_count):
        source = MOUNTED_INPUT["resource"]
        container = self.containers["resource"]
        receipt = self.invoke("resource", "verify-manifest", digest)
        digests = {item["sha256"] for item in assets}
        require(receipt["manifestSha256"] == digest and receipt["objects"] == len(digests)
                and receipt["bytes"] == byte_count, "对象存储整批回读与精确发行清单不符")
        if destination is None:
            return receipt
        destination.mkdir(mode=0o700)
        (destination / "objects").mkdir(mode=0o700)
        scratch = "/tmp/bizatlas-objects-" + uuid4().hex
        try:
            backed_up = self.invoke("resource", "backup-manifest", digest, scratch)
            require(backed_up == receipt, "活跃桶备份与刚校验的对象清单不符")
            # 备份落在容器 tmpfs。由容器内读取内容，避免 Docker cp 看不到该挂载。
            manifest = docker("exec", container, "cat", source)
            require(sha256(manifest).hexdigest() == digest, "复制后的对象清单摘要不符")
            with (destination / "manifest.json").open("xb") as output:
                output.write(manifest)
            for expected in sorted(digests):
                name = f"{expected}.png"
                original = docker("exec", container, "cat", f"{scratch}/{name}")
                require(len(original) <= MAX_ASSET_BYTES and sha256(original).hexdigest() == expected, "对象备份摘要不符")
                with (destination / "objects" / name).open("xb") as output:
                    output.write(original)
        finally:
            try:
                docker("exec", container, "rm", "-rf", "--", scratch)
            except (OSError, ValueError, subprocess.TimeoutExpired):
                # 容器退出时 tmpfs 自行回收，保留原始备份异常或已校验的导出结果。
                print("未能清理容器内的临时媒体副本", file=sys.stderr)
        return {**receipt, "backupVerified": True}


def private_credential(path, pattern, label):
    require(path.is_file() and not path.is_symlink() and not path.stat().st_mode & 0o077
            and path.stat().st_size <= 16 * 1024, f"{label}须使用仅所有者可读的普通文件")
    secret = path.read_text(encoding="ascii").strip()
    require(re.fullmatch(pattern, secret), f"{label}值无效")
    return secret


def daily_token_claims(token, issuer):
    # 本地读取声明以核对目标范围，实际令牌验签由 Gateway 或 Authority 负责。
    try:
        header, payload, signature = token.split(".")
        require(header and payload and signature, "日常令牌须使用签发的 JWT")
        claims = json.loads(base64.urlsafe_b64decode(payload + "=" * (-len(payload) % 4)))
        audience = claims["aud"] if isinstance(claims["aud"], list) else [claims["aud"]]
        require(claims["iss"] == issuer and "bizatlas-v2" in audience, "日常令牌发行者或受众不符")
        return claims
    except (KeyError, TypeError, ValueError) as failure:
        raise ValueError("日常令牌格式、发行者或受众无效") from failure


def gateway_reader(origin, *, token=None):
    endpoint = urlsplit(origin)
    require(endpoint.scheme == "http" and endpoint.hostname == "127.0.0.1"
            and endpoint.port and not any((endpoint.path, endpoint.query, endpoint.fragment,
                                          endpoint.username, endpoint.password)), "对账需配置回环网关地址")
    if token is None:
        token = os.environ.get("BIZATLAS_V2_RELEASE_READ_BEARER", "")
    require(token != "" and token.isascii() and not any(char.isspace() for char in token), "缺少参考对账令牌")
    opener = build_opener(ProxyHandler({}), NoRedirect())

    def read(path, media_type, limit):
        with opener.open(Request(origin + path, headers={"Authorization": "Bearer " + token}), timeout=10) as reply:
            require(reply.headers.get_content_type() == media_type, "网关响应的媒体类型不符")
            data = reply.read(limit + 1)
        require(len(data) <= limit, "网关响应超出读取预算")
        return data

    return read


def assets_for_release(manifest, sequence):
    assets = [item for item in manifest["assets"] if item["sequence"] == sequence]
    require(0 < len(assets) <= 50, "清单需含本发行一至五十项素材")
    for item in assets:
        require(len(item["knowledgeId"]) <= 191 and KNOWLEDGE_ID.fullmatch(item["knowledgeId"])
                and type(item["version"]) is int and 0 < item["version"] <= 9_999_999_999
                and ASSET_ID.fullmatch(item["assetId"]) and SHA256.fullmatch(item["sha256"]), "素材登记不符合精确引用约定")
    return assets


def verify(args):
    catalog, catalog_sha = read_document(args.catalog)
    sequence = catalog["sequence"]
    require(type(sequence) is int and 0 < sequence <= 999_999_999 and SHA256.fullmatch(catalog["sourceSha256"]), "目录的发行或摘要无效")
    require(KNOWLEDGE_ID.fullmatch(args.module) and len(args.module) <= 191
            and any(module["key"] == args.module for module in catalog["modules"]), "目录清单缺少要对账的模块")
    manifest, manifest_sha = read_document(args.resources)
    require(manifest_sha == args.resources_sha256, "素材清单与登记摘要不符")
    assets = assets_for_release(manifest, sequence)
    project = getattr(args, "compose_project", None)
    daily = getattr(args, "daily_project", None)
    destination = getattr(args, "backup_resources", None)
    require(not (project and daily), "只接受一个验收或日常项目")
    project = daily or project
    require(destination is None or project is not None, "对象备份需指定独立 Compose 项目")
    fixture = getattr(args, "fixture_config", None)
    if daily:
        require(sequence == DAILY_RELEASE and not fixture and args.reader_token_file and args.keycloak,
                "日常回读须使用 R81、目标 Keycloak 及签发给真实读者的短期令牌文件")
    else:
        require(fixture is None or project is not None, "验收身份配置只能用于同一 Compose 项目")
        require(not getattr(args, "reader_token_file", None) and not getattr(args, "keycloak", None),
                "日常读者令牌应与日常项目一起使用")
    containers = AcceptanceProjections(project, args.gateway, daily=bool(daily)) if project else None
    token = containers.baseline_token(fixture) if fixture else None
    if daily:
        issuer = containers.installed_issuer("gateway", args.keycloak)
        token = private_credential(args.reader_token_file, r"[A-Za-z0-9_.-]{40,16383}", "日常读者令牌")
        claims = daily_token_claims(token, issuer)
        require({"catalog.read", "resource.reference.read", "knowledge.membership.read"} <= set(claims.get("scope", "").split()),
                "日常读者令牌缺少目录及原图读取用途")
    fetch = gateway_reader(args.gateway, token=token)
    module = json.loads(fetch(f"/api/v2/catalog/releases/{sequence}/modules/{args.module}", "application/json", 64 * 1024))
    require(module["sequence"] == sequence and module["sourceSha256"] == catalog["sourceSha256"]
            and module["moduleKey"] == args.module, "MySQL 目录与登记发行不一致")
    search = (containers.projection("projection-reconciliation", "check", catalog_sha) if containers
              else projection("projection-reconciliation", "check", args.catalog))
    require(search["sequence"] == sequence and search["sourceSha256"] == catalog["sourceSha256"]
            and search["indexed"] == search["matched"] == search["expected"] == len(catalog["modules"]),
            "Elasticsearch 目录数量或来源不一致")
    if containers:
        _, graph_sha = read_document(args.graph)
        graph = containers.projection("graph", "status", graph_sha)
    else:
        graph = projection("graph-projection", "status", args.graph)
    require(graph["sequence"] == sequence and all(graph[key] is True for key in ("markerMatches", "nodesMatch", "edgesMatch")),
            "Neo4j 与登记图谱不一致")
    pictures = []
    for asset in assets:
        path = (f"/api/v2/resources/reference/releases/{sequence}/knowledge/{asset['knowledgeId']}/"
                f"{asset['version']}/images/{asset['assetId']}")
        data = fetch(path, "image/png", MAX_ASSET_BYTES)
        require(sha256(data).hexdigest() == asset["sha256"], "在线素材内容与登记摘要不符")
        pictures.append({"assetId": asset["assetId"], "sha256": asset["sha256"], "bytes": len(data)})
    receipt = {"sequence": sequence, "catalog": {"moduleKey": args.module, "sourceSha256": catalog["sourceSha256"]},
               "search": search, "graph": graph, "resourceManifestSha256": manifest_sha, "resources": pictures}
    if containers:
        receipt["composeProject"] = project
        unique_bytes = {picture["sha256"]: picture["bytes"] for picture in pictures}
        receipt["resourceStorage"] = containers.resources(manifest_sha, destination, assets, sum(unique_bytes.values()))
    return receipt


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--catalog", type=Path, required=True)
    parser.add_argument("--module", required=True)
    parser.add_argument("--graph", type=Path, required=True)
    parser.add_argument("--resources", type=Path, required=True)
    parser.add_argument("--resources-sha256", required=True)
    parser.add_argument("--gateway", default="http://127.0.0.1:18811")
    parser.add_argument("--compose-project", help="复用隔离 Compose 容器检查 Elasticsearch、Neo4j、对象桶")
    parser.add_argument("--daily-project", help="按日常运行标记回读正式或迁移预演项目")
    parser.add_argument("--keycloak", help="日常目标 Keycloak 回环地址")
    parser.add_argument("--reader-token-file", type=Path, help="获准读者的日常短期 Bearer 私有文件")
    parser.add_argument("--backup-resources", type=Path, help="实际对象桶的只读备份输出新目录")
    parser.add_argument("--fixture-config", type=Path, help="使用项目 Keycloak 的受限验收身份文件获取只读令牌")
    try:
        print(json.dumps(verify(parser.parse_args()), ensure_ascii=False, indent=2))
    except (ValueError, KeyError, TypeError, OSError, IndexError, subprocess.TimeoutExpired) as error:
        print(f"参考发行对账失败 · {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
