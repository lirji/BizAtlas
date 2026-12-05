"""Exercise the isolated Linux reference governance workflow and verify physical message positions."""

import argparse
import base64
import csv
from hashlib import sha256
import json
import os
from pathlib import Path
import re
import secrets
import signal
import subprocess
import sys
import time
from urllib.error import HTTPError
from urllib.parse import quote, urlencode, urlsplit
from urllib.request import HTTPRedirectHandler, ProxyHandler, Request, build_opener
from uuid import UUID, uuid4, uuid5

PROJECT_PREFIX = "bizatlas-v2-acceptance"
REALM = "bizatlas-v2"
CLIENT = "bizatlas-acceptance-probe"
TOPIC = "bizatlas_v2_knowledge_governance_acceptance"
NAMESPACE = "acceptance"
SEARCH_INDEX = "bizatlas-v2-knowledge-sandbox-acceptance"
DAILY_TOPIC = "bizatlas_v2_knowledge_governance_daily"
DAILY_NAMESPACE = "daily"
DAILY_INDEX = "bizatlas-v2-knowledge-daily"
DATABASES = ("bizatlas_v2_governance_sandbox_acceptance", "bizatlas_v2_production_write_acceptance",
             "bizatlas_v2_planning_write_acceptance")
VIEW = "knowledge.membership.read"
CATALOG = "catalog.read"
GOVERNANCE = "/api/v2/knowledge/reference/governance"
RELEASES = "/api/v2/knowledge/reference/releases"
ROLE_PATH = "/api/v2/account/reference/readers"
SCOPES = {
    "author": ("production.draft.read production.draft.write knowledge.review.read knowledge.review.submit"
               " planning.read planning.write"),
    "reviewer": "knowledge.review.read knowledge.review.decide",
    "publisher": "knowledge.review.read knowledge.review.release knowledge.review.withdraw",
    "manager": "identity.workspace.manage identity.organization.manage",
    "reader": "production.draft.read knowledge.search.read",
    "baseline": CATALOG + " resource.reference.read knowledge.search.read planning.read",
    "assistant": (CATALOG + " assistant.explain assistant.history.read assistant.history.write knowledge.assistant.history"
                  " knowledge.search.read knowledge.assistant.context"),
    "projection": "knowledge.projection.read knowledge.projection.rebuild knowledge.graph.rebuild",
}
for actor in SCOPES:
    SCOPES[actor] += " " + VIEW

EVENT_TYPES = {"publish": "KnowledgeVersionPublished.v1", "withdraw": "KnowledgeVersionWithdrawn.v1"}
GROUPS = {
    "publish": ("bizatlas_v2_search_release_", "bizatlas_v2_graph_release_"),
    "withdraw": ("bizatlas_v2_search_withdrawal_", "bizatlas_v2_graph_governance_"),
}
MAX_REPLY = 2 * 1024 * 1024
MAX_RECOVERY_EVENTS = 120
CHECKPOINT_VERSION = "bizatlas-v2-governance-recovery/v1"
STORAGE_SERVICES = frozenset({"mysql", "redis", "elasticsearch", "neo4j", "rocketmq-nameserver",
                              "rocketmq", "minio", "nacos", "otel", "prometheus", "grafana", "loki", "tempo"})
RECOVERY_SERVICES = STORAGE_SERVICES | {"keycloak", "authority", "catalog", "search", "graph", "resource"}
COMPOSE_FILE = Path(__file__).resolve().parents[1] / "runtime" / "compose.acceptance.yaml"


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


HTTP = build_opener(ProxyHandler({}), NoRedirect())


def require(ok, message):
    if not ok:
        raise ValueError(message)


def check_origin(origin):
    parsed = urlsplit(origin)
    require(parsed.scheme == "http" and parsed.hostname == "127.0.0.1" and parsed.port
            and parsed.port != 15173 and origin == f"http://127.0.0.1:{parsed.port}", "需要隔离环境的回环地址")
    return origin


def private_json(path, data):
    with os.fdopen(os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), "w") as stream:
        stream.write(json.dumps(data, ensure_ascii=False, indent=2) + "\n")


def configure(args):
    web_origin = check_origin(args.web_origin)
    keycloak = check_origin(args.keycloak)
    web_secret = os.environ.get("ACCEPTANCE_WEB_CLIENT_SECRET", "")
    require(len(web_secret) >= 16, "请通过环境变量注入隔离浏览器客户端凭据")
    require(args.config != args.realm_output and not args.config.exists() and not args.realm_output.exists(),
            "隔离身份文件需使用新路径")
    users = {role: {"username": f"acceptance-{role}", "password": secrets.token_hex(24),
                    "scope": scope, "subject": str(uuid4())} for role, scope in SCOPES.items()}
    client_secret = secrets.token_hex(32)
    scopes = sorted({scope for row in users.values() for scope in row["scope"].split()})
    client_scopes = [{"name": scope, "protocol": "openid-connect", "attributes": {"include.in.token.scope": "true"}}
                     for scope in scopes]
    client_scopes.append({"name": "basic", "protocol": "openid-connect",
                          "attributes": {"include.in.token.scope": "false"},
                          "protocolMappers": [{"name": "sub", "protocol": "openid-connect",
                                               "protocolMapper": "oidc-sub-mapper",
                                               "config": {"access.token.claim": "true", "introspection.token.claim": "true"}}]})
    clients = []
    for client_id, secret, browser in ((CLIENT, client_secret, False), (args.web_client, web_secret, True)):
        clients.append({"clientId": client_id, "secret": secret, "enabled": True, "publicClient": False,
                        "protocol": "openid-connect", "fullScopeAllowed": False, "standardFlowEnabled": browser,
                        "directAccessGrantsEnabled": not browser, "serviceAccountsEnabled": False,
                        "redirectUris": [web_origin + "/login/oauth2/code/bizatlas-v2-web"] if browser else [],
                        "webOrigins": [web_origin] if browser else [],
                        "defaultClientScopes": ["basic"], "optionalClientScopes": scopes,
                        "protocolMappers": [{"name": "api-audience", "protocol": "openid-connect",
                                             "protocolMapper": "oidc-audience-mapper",
                                             "config": {"included.custom.audience": "bizatlas-v2",
                                                        "access.token.claim": "true", "id.token.claim": "false"}}]})
    realm = {"realm": REALM, "enabled": True, "sslRequired": "none", "registrationAllowed": False,
             "accessTokenLifespan": 300, "bruteForceProtected": True,
             "roles": {"realm": [{"name": role} for role in users]}, "clientScopes": client_scopes, "clients": clients,
             "scopeMappings": [{"clientScope": scope,
                                "roles": [role for role, row in users.items() if scope in row["scope"].split()]}
                               for scope in scopes],
             "users": [{"id": row["subject"], "username": row["username"], "enabled": True, "emailVerified": True,
                        "firstName": "Acceptance", "lastName": role, "email": row["username"] + "@isolated.example",
                        "realmRoles": [role],
                        "credentials": [{"type": "password", "value": row["password"], "temporary": False}]}
                       for role, row in users.items()]}
    private_json(args.realm_output, realm)
    private_json(args.config, {"issuer": keycloak + "/realms/" + REALM, "clientId": CLIENT, "clientSecret": client_secret,
                               "users": users})
    return {"state": "prepared", "identities": sorted(users)}


def http(origin, path, status, *, token=None, method="GET", body=None, key=None, form=None):
    headers = {}
    if token is not None:
        headers["Authorization"] = "Bearer " + token
    if key is not None:
        headers["Idempotency-Key"] = str(key)
    if body is not None:
        headers["Content-Type"] = "application/json"
        data = json.dumps(body).encode()
    elif form is not None:
        headers["Content-Type"] = "application/x-www-form-urlencoded"
        data = urlencode(form).encode()
    else:
        data = None
    try:
        reply = HTTP.open(Request(origin + path, headers=headers, method=method, data=data), timeout=15)
    except HTTPError as failure:
        reply = failure
    with reply:
        raw = reply.read(MAX_REPLY + 1)
        require(len(raw) <= MAX_REPLY, "响应超出接受预算")
        if reply.status != status:
            raise ValueError(f"{method} {path.split('?')[0]} HTTP {reply.status}，预期 {status}")
        payload = json.loads(raw) if raw and reply.headers.get_content_type() == "application/json" else None
        return payload


def load_config(path):
    require(path.stat().st_mode & 0o077 == 0, "身份配置应为私有文件（chmod 600）")
    config = json.loads(path.read_text())
    require(config["issuer"].endswith("/realms/" + REALM) and config["clientId"] == CLIENT, "身份配置不属于验收 realm")
    check_origin(config["issuer"].removesuffix("/realms/" + REALM))
    require(set(config["users"]) == set(SCOPES), "身份配置缺少验收账号")
    for role, row in config["users"].items():
        require(row["scope"] == SCOPES[role] and row["username"] == f"acceptance-{role}", "验收账号或 scope 不符")
        require(str(UUID(row["subject"])) == row["subject"] and row["password"], "验收账号主体或凭据无效")
    return config


def login(config, actor):
    user = config["users"][actor]
    response = http(config["issuer"], "/protocol/openid-connect/token", 200, method="POST", form={
        "grant_type": "password", "client_id": config["clientId"], "client_secret": config["clientSecret"],
        "username": user["username"], "password": user["password"], "scope": "openid " + user["scope"],
    })
    require(set(response["scope"].split()) - {"openid"} == set(user["scope"].split()), "令牌 scope 与账号场景不一致")
    token = response["access_token"]
    payload = token.split(".")[1]
    identity = json.loads(base64.urlsafe_b64decode(payload + "=" * (-len(payload) % 4)))
    require(identity["sub"] == user["subject"] and identity["iss"] == config["issuer"], "签发主体或发行方不匹配")
    return token


class Topology:
    def __init__(self, project, env_file, profile="enterprise"):
        require(re.fullmatch(PROJECT_PREFIX + r"(?:-[a-z0-9][a-z0-9-]{0,22})?", project), "需要独立验收项目名")
        self.project = project
        self.profile = profile
        self.files = [str(COMPOSE_FILE)]
        if profile == "local":
            self.files.append(str(COMPOSE_FILE.with_name("compose.acceptance.local.yaml")))
        self.command = ["docker", "compose", "--project-name", project, "--env-file", str(env_file.resolve()),
                        "-f", str(COMPOSE_FILE)]
        if profile == "local":
            # profile 仅允许定位已运行的容器，业务演练不因探针补装组件或扩大拓扑。
            self.command.extend(("-f", self.files[-1], "--profile", "*"))

    def compose(self, *args, text=None, timeout=35, environment=None):
        operation = " ".join(args[:3])
        try:
            result = subprocess.run([*self.command, *args], input=text, text=True, capture_output=True, timeout=timeout,
                                    env=os.environ | (environment or {}))
        except subprocess.TimeoutExpired:
            raise ValueError(f"验收 Compose 操作超时 · {operation} · {timeout} 秒") from None
        # 子进程可持有凭据。报错只登记本地操作位置，不把 stdout/stderr 扩散到公共回执。
        require(result.returncode == 0, f"验收 Compose 操作失败 · {operation} · 退出码 {result.returncode}")
        return result.stdout.strip()

    def check_service(self, service):
        ids = self.compose("ps", "-q", service).splitlines()
        require(len(ids) == 1 and re.fullmatch("[0-9a-f]{12,64}", ids[0]), f"验收服务缺少唯一运行实例 · {service}")
        options = subprocess.run(["docker", "inspect", ids[0]], check=True, capture_output=True, text=True, timeout=10)
        row = json.loads(options.stdout)[0]
        labels = row["Config"]["Labels"]
        require(labels["com.docker.compose.project"] == self.project and labels["com.docker.compose.service"] == service
                and (self.profile != "local" or labels.get("com.docker.compose.project.config_files", "").split(",") == self.files)
                and row["State"]["Running"], f"服务脱离验收项目 · {service}")

    def require_quiet(self, recovery=False):
        result = subprocess.run(["docker", "ps", "--filter", f"label=com.docker.compose.project={self.project}",
                                 "--format", '{{.Label "com.docker.compose.service"}}'],
                                check=True, capture_output=True, text=True, timeout=15)
        running = set(result.stdout.splitlines())
        allowed = RECOVERY_SERVICES if recovery else STORAGE_SERVICES
        require(running <= allowed, "治理停写边界仍有活动入口 · " + ", ".join(sorted(running - allowed)))

    def check_port(self, service, container_port, origin):
        self.check_service(service)
        require(self.compose("port", service, str(container_port)) == check_origin(origin).removeprefix("http://"),
                f"回环入口未绑定到验收容器 · {service}")

    def mysql(self, query):
        return self.compose("exec", "-T", "mysql", "sh", "-ce",
                            'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot -sNr --default-character-set=utf8mb4',
                            text=query)

    def admin(self, *args):
        return self.compose("exec", "-T", "rocketmq", "sh", "-ce", 'exec "$ROCKETMQ_HOME/bin/mqadmin" "$@"',
                            "mqadmin", *args, "-n", "rocketmq-nameserver:9876")

    def elastic(self, path):
        result = self.compose("exec", "-T", "elasticsearch", "sh", "-ce",
                              'exec curl -fsS --max-time 10 -u "elastic:$ELASTIC_PASSWORD" "http://127.0.0.1:9200$1"',
                              "curl", path)
        return json.loads(result)["_source"]

    def neo4j(self, query):
        # 对账期间限制 Cypher Shell 的 JVM，给同容器的图数据库保留内存。
        return self.compose("exec", "-T", "neo4j", "sh", "-ce",
                            'JAVA_OPTS="-Xms24m -Xmx96m -XX:ActiveProcessorCount=1" '
                            'exec cypher-shell -a bolt://localhost:7687 -d neo4j -u "${NEO4J_AUTH%%/*}" '
                            '-p "${NEO4J_AUTH#*/}" --format plain',
                            text=query)

    def check_governance_topic(self):
        for service in ("authority", "search", "graph"):
            configured = self.compose("exec", "-T", service, "printenv", "BIZATLAS_V2_GOVERNANCE_TOPIC")
            require(configured == TOPIC, f"治理程序未使用已登记的独立主题 · {service}")

    def advance(self, kind, token, polls):
        # 本地与读取任务混跑时需要为限额内的临时 JVM 启动留出时间。
        relay_timeout, consumer_timeout = (90, 90) if self.profile == "local" else (45, 60)
        self.compose("exec", "-T", "authority", "java", "-Xmx112m", "-jar", "/opt/bizatlas/service.jar",
                     "relay-governance", "12", timeout=relay_timeout)
        self.consume(kind, token, polls, timeout=consumer_timeout)

    def consume(self, kind, token, polls, *, timeout):
        action = "consume-publication" if kind == "publish" else "consume-withdrawal"
        for service, bearer in (("search", "BIZATLAS_V2_SEARCH_PROJECTION_BEARER"),
                                ("graph", "BIZATLAS_V2_GRAPH_REBUILD_BEARER")):
            value = token() if callable(token) else token
            authority = "BIZATLAS_V2_AUTHORITY_ORIGIN"
            self.compose("exec", "-T", "-e", bearer, "-e", authority, service,
                         "java", "-Xmx112m", "-jar", "/opt/bizatlas/service.jar", action, str(polls), timeout=timeout,
                         environment={bearer: value, authority: "http://127.0.0.1:18814"})

    def replay(self, event_id, command_id):
        response = self.compose("exec", "-T", "authority", "java", "-Xmx112m", "-jar", "/opt/bizatlas/service.jar",
                                "replay-governance", event_id, command_id, "恢复已停写的独立治理事件封存", timeout=55)
        receipt = exact_replay_receipt(response)
        require(receipt["eventId"] == event_id and receipt["commandId"] == command_id
                and receipt["targetTopic"] == TOPIC and receipt["brokerMessageId"], "权威回放回执与封存事件不符")
        return receipt


class DailyTopology(Topology):
    """只读回查由正式运行工具登记的项目，既不装载夹具凭据，也不主动处理治理消息。"""

    topic = DAILY_TOPIC
    namespace = DAILY_NAMESPACE
    search_index = DAILY_INDEX

    def __init__(self, project):
        require(re.fullmatch(r"bizatlas-v2-formal|bizatlas-v2-cutover-[a-z0-9][a-z0-9-]{0,23}", project),
                "只接受已登记的正式或迁移预演项目")
        context = self.docker("context", "show")
        host = self.docker("context", "inspect", context, "--format", "{{.Endpoints.docker.Host}}")
        require(host.startswith("unix://") and os.environ.get("DOCKER_HOST", host).startswith("unix://"),
                "只允许通过本机 Docker Unix socket 核对")
        self.project = project
        self.services = {}
        mode = self.docker("inspect", "--format", '{{index .Config.Labels "io.bizatlas.v2.runtime"}}', self.service("mysql"))
        require(mode == ("formal" if project == "bizatlas-v2-formal" else "rehearsal"),
                "MySQL 未由正式运行工具登记为匹配的环境")
        for service, variable, expected in (
            ("authority", "BIZATLAS_V2_GOVERNANCE_TOPIC", self.topic),
            ("search", "BIZATLAS_V2_GOVERNANCE_TOPIC", self.topic),
            ("graph", "BIZATLAS_V2_GOVERNANCE_TOPIC", self.topic),
            ("search", "BIZATLAS_V2_SEARCH_PUBLICATION_INDEX", self.search_index),
            ("graph", "BIZATLAS_V2_GRAPH_PROJECTION_NAMESPACE", self.namespace),
        ):
            require(self.compose("exec", "-T", service, "printenv", variable) == expected,
                    f"治理常驻程序运行配置不符 · {service} · {variable}")

    @staticmethod
    def docker(*args, text=None, timeout=30):
        try:
            result = subprocess.run(["docker", *args], input=text, text=True, capture_output=True, timeout=timeout)
        except subprocess.TimeoutExpired:
            raise ValueError(f"正式治理回查超时 · {args[0]}") from None
        require(result.returncode == 0, f"正式治理回查失败 · {args[0]} · 退出码 {result.returncode}")
        return result.stdout.strip()

    def service(self, service):
        if service not in self.services:
            ids = self.docker("ps", "-q", "--filter", f"label=com.docker.compose.project={self.project}",
                              "--filter", f"label=com.docker.compose.service={service}").splitlines()
            require(len(ids) == 1 and re.fullmatch(r"[a-f0-9]{12,64}", ids[0]), f"缺少唯一运行实例 · {service}")
            self.services[service] = ids[0]
        return self.services[service]

    def compose(self, *args, text=None, timeout=35, environment=None):
        require(args[:2] == ("exec", "-T") and environment is None, "正式治理仅允许本机只读回查")
        service, *command = args[2:]
        if service in {"authority", "search", "graph"}:
            require(command[0] == "printenv" and len(command) == 2, "正式 Java 服务只读取登记项")
        elif service == "mysql":
            require(text and all(statement.lstrip().startswith("SELECT ") for statement in text.split(";") if statement.strip()),
                    "正式 MySQL 只回读已登记查询")
        elif service == "rocketmq":
            require(len(command) > 4 and command[4] in {"consumerProgress", "queryMsgByKey"},
                    "正式 Broker 只回读消费位置和原消息定位")
        else:
            require(service == "elasticsearch" or service == "neo4j" and text and text.startswith("MATCH "),
                    "正式投影只读取回执和墓碑")
        return self.docker("exec", "-i", self.service(service), *command, text=text, timeout=timeout)


def quoted_sql(value):
    return "_utf8mb4 X'" + value.encode().hex() + "'"


def fixture_role(role):
    return "ADMIN" if role in ("author", "reviewer", "publisher", "manager") else "READER"


def bind(args, topology):
    config = load_config(args.config)
    topology.check_service("mysql")
    topology.check_port("keycloak", 8080, config["issuer"].removesuffix("/realms/" + REALM))
    for actor in SCOPES:
        login(config, actor)
    issuer = quoted_sql(config["issuer"])
    writes = ["START TRANSACTION;"]
    for database in DATABASES:
        for role, row in config["users"].items():
            login_key = quoted_sql(row["username"])
            person_key = quoted_sql(row["username"] + "-fixture")
            subject = quoted_sql(row["subject"])
            app_role = fixture_role(role)
            writes.extend((f"INSERT INTO {database}.account(login_key,person_key) VALUES ({login_key},{person_key}) "
                           "ON DUPLICATE KEY UPDATE login_key=login_key;",
                           f"INSERT INTO {database}.external_identity_binding(issuer,subject,account_id) "
                           f"SELECT {issuer},{subject},a.id FROM {database}.account a "
                           f"WHERE a.login_key={login_key} AND a.person_key={person_key} AND a.status='ACTIVE' "
                           "ON DUPLICATE KEY UPDATE state=state;",
                           f"INSERT INTO {database}.workspace_grant(workspace_id,account_id,role_code,domain_code) "
                           f"SELECT w.id,a.id,'{app_role}','*' FROM {database}.workspace w "
                           f"JOIN {database}.account a ON a.login_key={login_key} AND a.person_key={person_key} "
                           f"JOIN {database}.external_identity_binding b ON b.account_id=a.id AND b.issuer={issuer} "
                           f"AND b.subject={subject} AND b.state='ACTIVE' WHERE w.workspace_key='reference' "
                           "ON DUPLICATE KEY UPDATE domain_code=domain_code;"))
    writes.append("COMMIT;")
    topology.mysql("\n".join(writes))
    expected = {f"{row['username']}\t{row['subject']}\t{fixture_role(role)}"
                for role, row in config["users"].items()}
    for database in DATABASES:
        rows = topology.mysql(f"SELECT a.login_key,CAST(b.subject AS CHAR CHARACTER SET utf8mb4),g.role_code "
                              f"FROM {database}.account a "
                              f"JOIN {database}.external_identity_binding b ON b.account_id=a.id AND b.issuer={issuer} "
                              f"JOIN {database}.workspace_grant g ON g.account_id=a.id "
                              f"JOIN {database}.workspace w ON w.id=g.workspace_id AND w.workspace_key='reference' "
                              "WHERE a.login_key LIKE 'acceptance-%' AND a.status='ACTIVE' AND b.state='ACTIVE' "
                              "AND g.domain_code='*';")
        require(set(rows.splitlines()) == expected, f"身份与应用授权回读未齐 · {database}")
    return {"state": "passed", "scope": "engineering-fixture", "databases": list(DATABASES), "identities": sorted(SCOPES)}


def positions(raw, expected_topic=TOPIC):
    outputs = {}
    for line in raw.splitlines():
        if not line.startswith(expected_topic + " ") and not line.startswith(expected_topic + "\t"):
            continue
        topic, broker, queue_id, high, next_offset, diff, inflight, *_ = line.split()
        key = (broker, int(queue_id))
        require(key not in outputs and min(int(queue_id), int(high), int(next_offset), int(diff), int(inflight)) >= 0
                and int(high) - int(next_offset) == int(diff), "Broker 位点格式或差值不符")
        outputs[key] = {"broker": broker, "queueId": int(queue_id), "endOffset": int(high),
                        "nextOffset": int(next_offset), "lag": int(diff), "inflight": int(inflight)}
    require(outputs, "Broker 未回读登记主题的物理队列位置")
    return outputs


def event_messages(raw, event_id, topic=TOPIC):
    rows = []
    for line in raw.splitlines():
        tokens = line.split()
        if len(tokens) < 4 or f"@{topic}@K@{event_id}@" not in tokens[3]:
            continue
        row = {"messageId": tokens[0], "queueId": int(tokens[1]), "offset": int(tokens[2])}
        require(row["queueId"] >= 0 and row["offset"] >= 0, "原事件物理位点无效")
        rows.append(row)
    require(rows, "未按原 UUID 查询到 Broker 物理投递")
    return rows


def verify_event(topology, event_id, *, allow_superseded=False):
    event_id = str(UUID(str(event_id)))
    topic = getattr(topology, "topic", TOPIC)
    namespace = getattr(topology, "namespace", NAMESPACE)
    index = getattr(topology, "search_index", SEARCH_INDEX)
    row = topology.mysql(f"SELECT event_id,event_type,knowledge_id,version_no,origin_sequence,policy_epoch,"
                         f"IF(published_at IS NULL,'pending','confirmed') FROM {DATABASES[0]}.governance_outbox "
                         f"WHERE event_id='{event_id}';").split("\t")
    require(len(row) == 7 and row[0] == event_id and row[6] == "confirmed", "权威 Outbox 未确认原事件")
    kind = next((kind for kind, event_type in EVENT_TYPES.items() if event_type == row[1]), None)
    require(kind and re.fullmatch(r"[a-z0-9][a-z0-9.-]{0,190}", row[2]), "原事件类型或精确知识标识无效")
    version, sequence, epoch = map(int, row[3:6])
    require(min(version, epoch, sequence) > 0, "原事件缺少有效的精确发行")
    groups = [prefix + namespace for prefix in GROUPS[kind]]
    published = event_messages(topology.admin("queryMsgByKey", "-t", topic, "-k", event_id, "-m", "32"), event_id, topic)
    offsets = [positions(topology.admin("consumerProgress", "-g", group), topic) for group in groups]
    require(offsets[0].keys() == offsets[1].keys(), "两个消费组未登记同一组物理队列")
    for message in published:
        keys = [key for key in offsets[0] if key[1] == message["queueId"]]
        require(len(keys) == 1 and all(group[keys[0]]["nextOffset"] > message["offset"] for group in offsets),
                "投影消费组未同时确认原事件位置")
        message["broker"] = keys[0][0]
    journal = topology.elastic(f"/{index}-journal/_doc/applied-{event_id}")
    expected = {"eventId": event_id, "type": row[1], "workspace": "reference", "knowledgeId": row[2],
                "version": version, "originSequence": sequence, "policyEpoch": epoch}
    require(all(journal[field] == value for field, value in expected.items()), "搜索持久回执与原事件不符")
    document_id = quote(f"{sequence}~{row[2]}~{version}", safe="")
    document = topology.elastic(f"/{index}/_doc/{document_id}")
    projected = {"workspace": "reference", "sequence": sequence, "knowledgeId": row[2], "version": version,
                 "eventId": event_id, "policyEpoch": epoch}
    superseded = allow_superseded and kind == "publish" and document.get("state") == "WITHDRAWN"
    if superseded:
        require(all(document.get(field) == projected[field] for field in ("workspace", "sequence", "knowledgeId", "version"))
                and str(UUID(document["eventId"])) == document["eventId"] and document["policyEpoch"] > epoch
                and set(document) == set(projected) | {"state"}, "较新撤回墓碑与原发布精确引用不符")
    else:
        require(all(document.get(field) == value for field, value in projected.items()), "搜索精确投影与原事件不符")
        if kind == "withdraw":
            require(document == projected | {"state": "WITHDRAWN"}, "搜索未保存与撤回事件一致的无正文墓碑")
        else:
            require(isinstance(document.get("indexedText"), str) and document["indexedText"]
                    and re.fullmatch(r"[a-f0-9]{64}", document.get("inputSha256", "")), "发布后搜索索引缺少已核验的正文")
    graph = topology.neo4j(f"MATCH (e:ReferenceGovernanceInbox {{key:'{namespace}:{event_id}'}}) "
                           "RETURN e.body AS body,e.sequence AS sequence,e.epoch AS epoch;").splitlines()
    require(len(graph) == 2, "图谱缺少唯一原事件持久回执")
    # Neo4j 5.26's plain shell emits driver strings with backslash-escaped quotes.
    body, graph_sequence, graph_epoch = next(csv.reader([graph[1]], skipinitialspace=True, escapechar="\\"))
    require(all(json.loads(body)[field] == value for field, value in expected.items())
            and int(graph_sequence) == sequence and int(graph_epoch) >= epoch, "图谱持久回执与原事件不符")
    if kind == "withdraw":
        marker = topology.neo4j(f"MATCH (v:ReferenceWithdrawal {{key:'{namespace}:{row[2]}@{version}'}}) "
                                "RETURN v.eventId,v.epoch;").splitlines()
        require(len(marker) == 2 and marker[1].replace('"', "").replace(" ", "") == f"{event_id},{epoch}",
                "图谱撤回标记与同次事件不符")
    return {"state": "passed", "outboxConfirmed": True, "event": expected, "messages": published,
            "consumerGroups": {group: list(position.values()) for group, position in zip(groups, offsets)},
            "searchJournal": True, "graphInbox": True, "withdrawalMarkers": kind == "withdraw",
            "publicationSupersededByWithdrawal": superseded}


def common_positions(topology):
    topic = getattr(topology, "topic", TOPIC)
    namespace = getattr(topology, "namespace", NAMESPACE)
    groups = {}
    for kind in GROUPS:
        names = [prefix + namespace for prefix in GROUPS[kind]]
        sets = [positions(topology.admin("consumerProgress", "-g", group), topic) for group in names]
        require(sets[0].keys() == sets[1].keys(), "相同事件类型的组缺少共同物理队列")
        groups[kind] = {"groups": dict(zip(names, [list(rows.values()) for rows in sets])),
                        "common": [{"broker": key[0], "queueId": key[1],
                                    "nextOffset": min(rows[key]["nextOffset"] for rows in sets),
                                    "observedEnd": max(rows[key]["endOffset"] for rows in sets)}
                                   for key in sets[0]]}
    caught_up = all(point["nextOffset"] == point["observedEnd"] for kind in groups.values() for point in kind["common"])
    return {"state": "observed", "topic": topic, "caughtUpAtObservation": caught_up, "watermarks": groups}


def verify_tail(topology, result):
    database = DATABASES[0] + ".governance_outbox"
    kinds = ",".join(f"'{event_type}'" for event_type in EVENT_TYPES.values())
    rows = topology.mysql(f"SELECT COUNT(*) FROM {database} WHERE published_at IS NULL;"
                          f"SELECT event_type,event_id FROM (SELECT event_type,event_id,ROW_NUMBER() OVER "
                          f"(PARTITION BY event_type ORDER BY policy_epoch DESC,event_id) AS topic_rank "
                          f"FROM {database} WHERE published_at IS NOT NULL AND event_type IN ({kinds})) AS confirmed "
                          "WHERE topic_rank=1 ORDER BY event_type;").splitlines()
    result["pendingOutbox"] = int(rows[0])
    result["relevantEventsCaughtUp"] = False
    require(result["pendingOutbox"] == 0, "权威出箱尚有未确认事件")
    entries = dict(line.split("\t") for line in rows[1:])
    require(set(entries) == set(EVENT_TYPES.values()), "缺少发布或撤回的最终业务事件")
    result["relevantTail"] = [verify_event(topology, event_id, allow_superseded=event_type == EVENT_TYPES["publish"])
                              for event_type, event_id in entries.items()]
    result["relevantEventsCaughtUp"] = True


def workflow(args, topology, result):
    config = load_config(args.config)
    topology.check_port("keycloak", 8080, config["issuer"].removesuffix("/realms/" + REALM))
    topology.check_port("authority", 18814, args.authority)
    origins = [args.authority]
    if args.authority_replica:
        topology.check_port("authority-replica", 18814, args.authority_replica)
        origins.append(args.authority_replica)
    result["authorityInstancesVerified"] = len(origins)
    topology.check_port("production", 18824, args.production)
    for service in ("mysql", "rocketmq", "search", "graph", "elasticsearch", "neo4j"):
        topology.check_service(service)
    topology.check_governance_topic()
    tokens = {actor: login(config, actor) for actor in ("author", "reviewer", "publisher", "manager", "reader", "projection")}
    checks = result["checks"] = []
    draft_id = str(args.run_id)
    result["draftId"] = draft_id

    def call(origin, path, actor, *, status=200, method="GET", body=None, label):
        start = time.monotonic()
        key = uuid5(args.run_id, label) if method in ("PUT", "POST") else None
        response = http(origin, path, status, token=tokens[actor], method=method, body=body, key=key)
        checks.append({"name": label, "status": status, "elapsedMs": round(1000 * (time.monotonic() - start), 1)})
        return response

    draft = call(args.production, "/api/v2/production/drafts/" + draft_id, "author", method="PUT", label="draft-saved",
                 body={"revision": 0, "content": {"title": f"隔离拓扑构拟知识 {args.run_id}", "summary": "核对工程验收",
                                                 "scope": "仅独立验收环境", "type": "FUNCTION",
                                                 "topic": args.topic, "domain": args.domain,
                                                 "fields": {"inputs": "独立凭据", "behavior": "核对精确回执", "outcome": "持久回读"}}})
    require(draft["id"] == draft_id and draft["revision"] == 1, "草稿修订回读不符")
    review = call(args.authority, f"{GOVERNANCE}/drafts/{draft_id}/reviews", "author", method="POST",
                  body={"revision": draft["revision"], "images": []}, label="review-frozen")
    review_path = f"{GOVERNANCE}/reviews/{int(review['reviewId'])}"
    result["reviewId"] = review["reviewId"]
    approval = {"action": "APPROVE", "reason": "独立验收身份复核构拟草稿"}
    # 同一作者拥有送审权限，审核人员的独立性仍单独核对。
    call(args.authority, review_path + "/decision", "author", method="POST", body=approval, status=403,
         label="author-approval-denied")
    call(args.authority, review_path + "/decision", "reviewer", method="POST", body=approval, label="review-approved")
    event = call(args.authority, review_path + "/release", "publisher", method="POST",
                 body={"reason": "独立参考发行验收"}, label="released")
    result["publication"] = event
    repeated = call(args.authority, review_path + "/release", "publisher", method="POST",
                    body={"reason": "独立参考发行验收"}, label="released")
    require(event == repeated, "同一发布命令重试产生了不同回执")
    checks[-1]["name"] = "released-replayed"
    topology.advance("publish", tokens["projection"], 2)
    result["publicationWatermark"] = verify_event(topology, UUID(event["eventId"]))
    release = f"{RELEASES}/{event['sequence']}"
    ref = f"{event['knowledgeId']}@{event['version']}"
    for index, origin in enumerate(origins):
        facets = call(origin, release + "/search-facets", "reader", method="POST", label=f"facets-warm-{index}",
                      body={"references": [ref], "browse": False, "filters": {}})
        require(len(facets["items"]) == 1, "授权读者预热同一精确候选失败")
    permissions = {"login": config["users"]["reader"]["username"]}
    try:
        call(args.authority, ROLE_PATH, "manager", method="PUT", body=permissions | {"granted": False},
             label="reader-revoked")
        for index, origin in enumerate(origins):
            call(origin, release + "/search-facets", "reader", method="POST", status=403, label=f"access-revoked-{index}",
                 body={"references": [ref], "browse": False, "filters": {}})
    finally:
        call(args.authority, ROLE_PATH, "manager", method="PUT", body=permissions | {"granted": True},
             label="reader-restored")
    withdrawal = call(args.authority, review_path + "/withdraw", "publisher", method="POST",
                      body={"reason": "构拟发行完成后按原精确版本撤回"}, label="withdrawn")
    result["withdrawal"] = withdrawal
    repeated = call(args.authority, review_path + "/withdraw", "publisher", method="POST",
                    body={"reason": "构拟发行完成后按原精确版本撤回"}, label="withdrawn")
    require(withdrawal == repeated, "同一撤回命令重试产生了不同回执")
    checks[-1]["name"] = "withdrawn-replayed"
    require(all(withdrawal[key] == event[key] for key in ("knowledgeId", "version", "sequence"))
            and withdrawal["policyEpoch"] > event["policyEpoch"], "撤回回执与发行精确版本不符")
    membership = f"{release}/membership/{event['knowledgeId']}/{event['version']}"
    for index, origin in enumerate(origins):
        call(origin, membership, "reader", status=404, label=f"withdrawal-hidden-{index}")
        expired = call(origin, release + "/search-facets", "reader", method="POST", label=f"facets-cold-{index}",
                       body={"references": [ref], "browse": False, "filters": {}})
        require(not expired["items"] and expired["policyEpoch"] == withdrawal["policyEpoch"], "撤回后分面仍披露或策略修订不符")
    topology.advance("withdraw", tokens["projection"], 2)
    result["withdrawalWatermark"] = verify_event(topology, UUID(withdrawal["eventId"]))


def exact_replay_receipt(output):
    for line in reversed(output.splitlines()):
        if not line.startswith("{"):
            continue
        try:
            candidate = json.loads(line)
        except json.JSONDecodeError:
            continue
        if isinstance(candidate, dict) and set(candidate) == {"eventId", "commandId", "targetTopic", "brokerMessageId"}:
            return candidate
    raise ValueError("权威回放缺少结构化命令回执")


def authoritative_checkpoint(topology):
    raw = topology.mysql(f"SELECT HEX(@@server_uuid), UTC_TIMESTAMP(6), epoch FROM {DATABASES[0]}.policy_clock WHERE id=1;"
                         f"SELECT event_id,event_type,knowledge_id,version_no,origin_sequence,policy_epoch,"
                         f"COALESCE(published_at,'pending') FROM {DATABASES[0]}.governance_outbox "
                         f"ORDER BY policy_epoch,event_id LIMIT {MAX_RECOVERY_EVENTS + 1};").splitlines()
    require(1 < len(raw) <= MAX_RECOVERY_EVENTS + 1, "封存需要实际治理事件且不能超过本次恢复计数上限")
    server, observed, epoch = raw[0].split("\t")
    events = []
    for line in raw[1:]:
        event, event_type, key, version, sequence, revision, confirmed_at = line.split("\t")
        require(confirmed_at != "pending", "出箱仍有待发送事件。先完成停写前追平，再重新封存")
        require(event_type in EVENT_TYPES.values() and re.fullmatch(r"[a-z0-9][a-z0-9.-]{0,190}", key)
                and 0 < int(version) and 0 < int(revision) <= int(epoch) and int(sequence) >= 1_000_000_000,
                "封存含历史或未支持的治理条目。必须单独按原发行和历史投影裁定")
        events.append({"eventId": str(UUID(event)), "type": event_type, "knowledgeId": key,
                       "version": int(version), "originSequence": int(sequence), "policyEpoch": int(revision),
                       "publishedAt": confirmed_at})
    require(set(event["type"] for event in events) == set(EVENT_TYPES.values()), "封存未同时覆盖真实发行和撤回")
    return {"serverId": bytes.fromhex(server).decode(), "observedAtUtc": observed, "policyEpoch": int(epoch), "events": events}


def seal_events(topology):
    topology.require_quiet()
    topology.check_service("mysql")
    snapshot = authoritative_checkpoint(topology)
    topology.require_quiet()
    return {"state": "passed", "checkpointVersion": CHECKPOINT_VERSION, "topic": TOPIC,
            "writeFenceObserved": True, "eventLimit": MAX_RECOVERY_EVENTS, **snapshot}


def restore_events(args, topology, result):
    with args.checkpoint.open("rb") as stream:
        source = stream.read(MAX_REPLY + 1)
    measured = sha256(source).hexdigest()
    require(len(source) <= MAX_REPLY and measured == args.checkpoint_sha256, "停写封存摘要不符")
    checkpoint = json.loads(source)
    require(checkpoint["state"] == "passed" and checkpoint["phase"] == "seal-events" and checkpoint["writeFenceObserved"]
            and checkpoint["checkpointVersion"] == CHECKPOINT_VERSION and checkpoint["topic"] == TOPIC
            and checkpoint["project"] != topology.project, "恢复必须使用不同项目的停写、同主题封存")
    result["checkpointSha256"] = measured
    result["sourceProject"] = checkpoint["project"]
    topology.require_quiet(recovery=True)
    for service in ("mysql", "authority", "search", "graph", "rocketmq", "elasticsearch", "neo4j"):
        topology.check_service(service)
    topology.check_governance_topic()
    target = authoritative_checkpoint(topology)
    fields = ("events", "policyEpoch")
    require(target["serverId"] != checkpoint["serverId"] and all(target[field] == checkpoint[field] for field in fields),
            "目标权威未精确恢复封存事件，或仍连接原 MySQL")
    config = load_config(args.config)
    topology.check_port("keycloak", 8080, config["issuer"].removesuffix("/realms/" + REALM))
    replayed = result["events"] = []
    started = time.monotonic()
    # 先安装撤回墓碑。恢复发布日志时，迟到的原发布只能保留墓碑并补齐消费回执。
    for kind in ("withdraw", "publish"):
        events = [event for event in target["events"] if event["type"] == EVENT_TYPES[kind]]
        entries = []
        for event in events:
            event_id = event["eventId"]
            command_id = str(uuid5(UUID(event_id), f"{topology.project}:{measured}"))
            entry = {"eventId": event_id, "type": event["type"], "state": "replay-pending", "commandId": command_id}
            replayed.append(entry)
            entries.append(entry)
            entry["replay"] = topology.replay(event_id, command_id)
            entry["state"] = "broker-confirmed"
        polls = max(2, len(events) + 1)
        topology.consume(kind, lambda: login(config, "projection"), polls, timeout=35 + 7 * polls + 8 * len(events))
        for entry in entries:
            verified = verify_event(topology, entry["eventId"], allow_superseded=kind == "publish")
            entry["verification"] = verified
            entry["state"] = "passed"
    topology.require_quiet(recovery=True)
    final = authoritative_checkpoint(topology)
    require(all(final[field] == target[field] for field in fields), "恢复期间权威出箱或策略发生写入漂移")
    result.update(state="passed", verifiedEvents=len(replayed), policyEpoch=target["policyEpoch"],
                  elapsedSeconds=round(time.monotonic() - started, 2),
                  supersededPublications=sum(bool(entry["verification"]["publicationSupersededByWithdrawal"])
                                             for entry in replayed))


def cache_snapshot(topology):
    stats = topology.compose("exec", "-T", "redis", "redis-cli", "INFO", "stats")
    counters = dict(row.split(":", 1) for row in stats.splitlines() if ":" in row)
    return {"hits": int(counters["keyspace_hits"]), "misses": int(counters["keyspace_misses"])}


def wait_ready(origin, path):
    deadline = time.monotonic() + 45
    while time.monotonic() < deadline:
        try:
            http(origin, path, 200)
            return
        except (ValueError, OSError):
            time.sleep(1)
    raise ValueError("故障演练后目录实例未恢复健康")


def cache_failure(args, topology, result):
    config = load_config(args.config)
    topology.check_port("keycloak", 8080, config["issuer"].removesuffix("/realms/" + REALM))
    names = ("catalog", "catalog-replica")
    origins = (args.catalog, args.catalog_replica)
    for name, origin in zip(names, origins):
        topology.check_port(name, 18812, origin)
    topology.check_service("mysql")
    topology.check_service("redis")
    require(args.cache_module != args.recovery_module and all(
        re.fullmatch(r"module\.[a-z0-9.-]{1,180}", module) for module in (args.cache_module, args.recovery_module)
    ), "故障与恢复需选择两个不同的 R81 模块")
    baseline = login(config, "baseline")
    port_path = "/actuator/health/readiness"

    def read(origin, module):
        start = time.monotonic()
        body = http(origin, f"/api/v2/catalog/releases/81/modules/{module}", 200, token=baseline)
        require(body["sequence"] == 81 and body["moduleKey"] == module
                and re.fullmatch(r"[a-f0-9]{64}", body["sourceSha256"]), "目录回源精确发行不符")
        return {"module": module, "sourceSha256": body["sourceSha256"],
                "elapsedMs": round(1000 * (time.monotonic() - start), 1)}

    result["healthy"] = [read(origin, args.cache_module) for origin in origins]
    require(result["healthy"][0]["sourceSha256"] == result["healthy"][1]["sourceSha256"], "故障前两实例的目录摘要不一致")
    try:
        topology.compose("stop", "redis")
        require(not topology.compose("ps", "--status", "running", "-q", "redis"), "Redis 未退出预期故障状态")
        # 重启独立副本排除故障前 2 个本地快照，确保捕获真正的数据库冷回源。
        topology.compose("restart", *names, timeout=45)
        for origin in origins:
            wait_ready(origin, port_path)
        result["redisDown"] = [read(origin, args.cache_module) for origin in origins]
        require(all(phase["sourceSha256"] == result["healthy"][0]["sourceSha256"] for phase in result["redisDown"]),
                "Redis 关闭后冷实例回源数据不一致")
    finally:
        recovery_start = time.monotonic()
        topology.compose("start", "redis")
        deadline = recovery_start + 35
        while time.monotonic() < deadline:
            try:
                if topology.compose("exec", "-T", "redis", "redis-cli", "PING") == "PONG":
                    result["redisRestoredMs"] = round(1000 * (time.monotonic() - recovery_start), 1)
                    break
            except ValueError:
                pass
            time.sleep(1)
        require("redisRestoredMs" in result, "故障演练后 Redis 未恢复")
    first = read(origins[0], args.recovery_module)
    before = cache_snapshot(topology)
    second = read(origins[1], args.recovery_module)
    after = cache_snapshot(topology)
    result["recovered"] = [first, second]
    result["redisRecoveryCounters"] = {"beforeSecondReplica": before, "afterSecondReplica": after}
    require(first["sourceSha256"] == second["sourceSha256"] == result["healthy"][0]["sourceSha256"]
            and after["hits"] > before["hits"], "双目录恢复后未观察到独立 Redis L2 命中")
    result["state"] = "passed"


def parse_args():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("phase", choices=("prepare-identities", "bind-identities", "round", "monitor", "positions", "cache-failure",
                                          "seal-events", "restore-events"))
    parser.add_argument("--project", default=PROJECT_PREFIX)
    parser.add_argument("--profile", choices=("enterprise", "local"), default="enterprise")
    parser.add_argument("--env-file", type=Path)
    parser.add_argument("--daily-observe", action="store_true", help="仅核对正式或预演项目的常驻治理回执")
    parser.add_argument("--config", type=Path)
    parser.add_argument("--realm-output", type=Path)
    parser.add_argument("--keycloak", default="http://127.0.0.1:28819")
    parser.add_argument("--web-origin", default="http://127.0.0.1:28800")
    parser.add_argument("--web-client", default="bizatlas-v2-web")
    parser.add_argument("--authority", default="http://127.0.0.1:28814")
    parser.add_argument("--authority-replica", help="企业扩展默认使用 28834，本机可显式登记第二实例")
    parser.add_argument("--production", default="http://127.0.0.1:28824")
    parser.add_argument("--catalog", default="http://127.0.0.1:28812")
    parser.add_argument("--catalog-replica", default="http://127.0.0.1:28832")
    parser.add_argument("--cache-module", default="module.manufacturing.plm-change")
    parser.add_argument("--recovery-module", default="module.manufacturing.aps-scheduling")
    parser.add_argument("--topic", default="ecommerce")
    parser.add_argument("--domain", default="domain.shop")
    parser.add_argument("--run-id", type=UUID)
    parser.add_argument("--event-id", type=UUID)
    parser.add_argument("--verify-tail", action="store_true", help="停写后按原事件核对两个带标签消费组，保留物理队列观测")
    parser.add_argument("--checkpoint", type=Path)
    parser.add_argument("--checkpoint-sha256")
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    if args.profile == "enterprise" and args.authority_replica is None:
        args.authority_replica = "http://127.0.0.1:28834"
    if args.phase in ("prepare-identities", "bind-identities", "round", "cache-failure", "restore-events") and not args.config:
        parser.error("当前阶段需要 --config")
    if args.phase == "prepare-identities" and not args.realm_output:
        parser.error("准备身份需要 --realm-output")
    if args.daily_observe and args.phase not in ("monitor", "positions"):
        parser.error("--daily-observe 只允许 monitor 或 positions")
    if args.phase != "prepare-identities" and not args.env_file and not args.daily_observe:
        parser.error("运行阶段需要 --env-file")
    if args.phase == "monitor" and not args.event_id:
        parser.error("单事件监控需要 --event-id")
    if args.verify_tail and args.phase != "positions":
        parser.error("--verify-tail 仅用于 positions")
    if args.phase == "round" and not (args.run_id and args.output):
        parser.error("每轮治理需要独立的 --run-id 和 --output")
    if args.phase in ("cache-failure", "seal-events", "restore-events") and not args.output:
        parser.error("故障与灾备阶段需要 --output")
    if args.phase == "restore-events" and not (args.checkpoint and args.checkpoint_sha256
                                                and re.fullmatch("[a-f0-9]{64}", args.checkpoint_sha256)):
        parser.error("恢复需要封存文件及其 SHA-256")
    if args.output and (args.output.exists() or not args.output.parent.is_dir()):
        parser.error("回执必须位于已存在的目录且使用新文件")
    return args


def interrupt(_number, _frame):
    raise KeyboardInterrupt()


def main():
    args = parse_args()
    signal.signal(signal.SIGTERM, interrupt)
    result = {"phase": args.phase, "state": "failed", "project": args.project}
    try:
        if args.phase == "prepare-identities":
            result.update(configure(args))
        else:
            topology = (DailyTopology(args.project) if args.daily_observe
                        else Topology(args.project, args.env_file, args.profile))
            if args.phase == "bind-identities":
                result.update(bind(args, topology))
            elif args.phase == "round":
                result["runId"] = str(args.run_id)
                workflow(args, topology, result)
                result["state"] = "passed"
            elif args.phase == "monitor":
                result.update(verify_event(topology, args.event_id, allow_superseded=True))
            elif args.phase == "cache-failure":
                cache_failure(args, topology, result)
            elif args.phase == "seal-events":
                result.update(seal_events(topology))
            elif args.phase == "restore-events":
                restore_events(args, topology, result)
            else:
                result.update(common_positions(topology))
                if args.verify_tail:
                    verify_tail(topology, result)
    except (KeyboardInterrupt, OSError, ValueError, KeyError, TypeError, IndexError, subprocess.SubprocessError) as failure:
        result["state"] = "failed"
        result["error"] = (str(failure) if isinstance(failure, (ValueError, KeyError, IndexError, TypeError))
                           else type(failure).__name__)
    if args.output:
        private_json(args.output, result)
    print(json.dumps({"phase": args.phase, "state": result["state"], "error": result.get("error")}
                     if args.output else result, ensure_ascii=False))
    return int(result["state"] == "failed")


if __name__ == "__main__":
    sys.exit(main())
