"""管理本机正式与正式隔离预演环境。源库停写及入口交接由迁移指挥统一执行。"""

import argparse
import base64
import json
import os
from pathlib import Path
import re
import runpy
import stat
import subprocess
import sys
from urllib.error import URLError
from urllib.parse import quote, urlencode

from formal_identity import (
    BATCH_WORKERS, REALM, SAFE_SECRET, WEB_CLIENT, approved_accounts, binding_sql, checked_subjects, client,
    private_text, realm_document, worker_clients,
)
from formal_scheduler import set_daily_schedule

RUNTIME = Path(__file__).resolve().parent
SOURCE_RUNTIME = RUNTIME.parents[1] / ".runtime"
V1_SOURCE = runpy.run_path(str(RUNTIME.parent / "scripts" / "v1-cutover-source.py"))
ACCEPTANCE = runpy.run_path(str(RUNTIME / "linux-acceptance.py"))
BaseWindow = ACCEPTANCE["Window"]
PROJECT = re.compile(r"bizatlas-v2-(?:formal|cutover-[a-z0-9]{1,18})")
FORMAL_PROJECT = "bizatlas-v2-formal"
FORMAL_WEB = 15173
FORMAL_MIGRATION_TABLES = 61
MODE_LABEL = "io.bizatlas.v2.runtime"
DAILY_MODE = "ACCEPTANCE_DAILY_MODE"
WRITES = "ACCEPTANCE_DAILY_WRITES"
FENCE = "ACCEPTANCE_DAILY_WRITE_FENCE"
BATCH_REVIEW = "ACCEPTANCE_DAILY_BATCH_REVIEW"
BATCH_REVIEW_ACTIVE = "ACCEPTANCE_DAILY_BATCH_REVIEW_ACTIVE"
BATCH_ACTIVE = "ACCEPTANCE_DAILY_BATCH_ACTIVE"
BATCH_REVIEW_MODE = "ACCEPTANCE_DAILY_BATCH_REVIEW_MODE"
BATCH_PERSONAL_OWNER = "ACCEPTANCE_DAILY_BATCH_PERSONAL_OWNER_PERSON_KEY"
ASSISTANT_LOCAL_FEATURES = ("ASSISTANT_AUTOMATIC_MEMORY", "ASSISTANT_REFERENCE_TASKS")
KEY_NAMES = ("ACCEPTANCE_ES_READ_KEY", "ACCEPTANCE_ES_WRITE_KEY")
KEY_LIFETIME = "90d"
DOMAIN_ACCOUNTS = {
    "AUTHORITY": "bizatlas_v2_governance_sandbox_acceptance",
    "PLANNING": "bizatlas_v2_planning_write_acceptance",
    "PRODUCTION": "bizatlas_v2_production_write_acceptance",
    "ASSISTANT": "bizatlas_v2_assistant_history_write_acceptance",
}
BASE_ACTIONS = ("plan", "preflight", "images", "up-infra", "configure", "seed-projections", "up", "health")
ACTIONS = BASE_ACTIONS + ("status", "stop", "restart", "stop-writes", "unlock-db", "prepare-realm",
                          "up-identity", "up-controlled", "publish-web", "grant-worker-roles", "bind-identities",
                          "precheck-writes", "enable-writes", "rotate-search-keys")


def project_lock(project):
    SOURCE_RUNTIME.mkdir(mode=0o700, exist_ok=True)
    return V1_SOURCE["owned_lock"](SOURCE_RUNTIME / f"{project}.lock")


class FormalWindow(BaseWindow):
    project_pattern = PROJECT
    realm = REALM
    # 正式首次启动包含 Quarkus 优化和 Liquibase 建表。容器健康后仍要等待目标 Realm 可发现。
    issuer_ready_seconds = 225
    # 用实际登录页验证 AMD64 模拟环境的冷启动和首次渲染。
    xxl_ready_seconds = 420
    http_health_timeouts = {"xxl-job": 15}
    nacos_identity = {"namespaceId": "bizatlas-v2-daily", "namespaceName": "BizAtlas V2 Daily"}
    bucket = "bizatlas-v2-daily"
    topics = ("bizatlas_v2_knowledge_governance_daily", "bizatlas_v2_reference_reconciliation_daily")
    index_patterns = ("bizatlas-v2-reference-sandbox-daily-r*", "bizatlas-v2-daily-reference-r*")

    def __init__(self, args):
        super().__init__(args)
        self.files += (RUNTIME / "compose.formal.yaml",)
        self.formal = args.project == FORMAL_PROJECT
        secrets = [value for name, value in self.values.items()
                   if value and name.endswith(("_PASSWORD", "_SECRET", "_SECRET_KEY"))]
        self.workers = worker_clients(self.values)
        if len(secrets) != len(set(secrets)):
            raise ValueError("正式中间件及客户端必须使用独立凭据")
        self.mode = "formal" if self.formal else "rehearsal"
        internal_settings = {DAILY_MODE, WRITES, FENCE, BATCH_ACTIVE, BATCH_REVIEW_ACTIVE}
        internal_settings.update(f"ACCEPTANCE_DAILY_{feature}_ACTIVE" for feature in ASSISTANT_LOCAL_FEATURES)
        if set(self.values).intersection(internal_settings):
            raise ValueError("环境类型、写权及数据库栅栏由启动器管理")
        self.web_port = int(self.values["ACCEPTANCE_WEB_PORT"])
        if not 1024 <= self.web_port <= 65535 or (self.web_port == FORMAL_WEB) != self.formal:
            raise ValueError("正式 Web 必须使用 15173，隔离预演必须使用独立端口")
        if self.values.get("ACCEPTANCE_WEB_CLIENT_ID", WEB_CLIENT) != WEB_CLIENT:
            raise ValueError("正式浏览器客户端必须使用已登记的名称")
        self.origin = f"http://127.0.0.1:{self.web_port}"
        self.identity_receipt = self.private / "identity-bindings.json"
        self.write_precheck = self.private / "write-precheck.json"
        self.source_fence = SOURCE_RUNTIME / "v1-write-fence"
        self.source_lock = SOURCE_RUNTIME / "v1-cutover.lock"

    def allowed_port(self, service, port):
        return port != FORMAL_WEB or self.formal and service == "web"

    def load(self):
        self.runtime = ACCEPTANCE["env_values"](self.generated)
        if DAILY_MODE not in self.runtime:
            self.save_runtime({DAILY_MODE: self.mode})
        if self.runtime[DAILY_MODE] != self.mode:
            raise ValueError("部署证据文件与项目环境不同")
        super().load()
        self.assert_configuration()

    def local_compose_environment(self):
        environment = super().local_compose_environment()
        # 正式库与目录的实测峰值超过预演限额，重建和预检必须使用同一预算。
        daily = self.formal
        environment["ACCEPTANCE_DAILY_MYSQL_LIMIT"] = "1792m" if daily else "1280m"
        environment["ACCEPTANCE_DAILY_CATALOG_LIMIT"] = "640m" if daily else "384m"
        focused = self.values.get("ACCEPTANCE_DAILY_FOCUSED_LEXICAL", "false")
        if focused not in ("true", "false"):
            raise ValueError("ACCEPTANCE_DAILY_FOCUSED_LEXICAL 需明确为 true 或 false")
        environment["ACCEPTANCE_DAILY_FOCUSED_LEXICAL_ACTIVE"] = focused
        write = self.runtime.get(WRITES) == "true"
        batch_release = write and set(BATCH_WORKERS) <= worker_clients(self.values).keys()
        review_requested = self.values.get(BATCH_REVIEW, "false")
        if review_requested not in ("true", "false"):
            raise ValueError(f"{BATCH_REVIEW} 需明确为 true 或 false")
        # 冻结送审和具名复核只写权威审核单，无需提前启动发行命令及投影。
        environment[BATCH_ACTIVE] = str(batch_release).lower()
        environment[BATCH_REVIEW_ACTIVE] = str(batch_release or (write and review_requested == "true")).lower()
        review_mode = self.values.get(BATCH_REVIEW_MODE, "ENTERPRISE")
        personal_owner = self.values.get(BATCH_PERSONAL_OWNER, "")
        if review_mode not in ("ENTERPRISE", "PERSONAL"):
            raise ValueError(f"{BATCH_REVIEW_MODE} 需为 ENTERPRISE 或 PERSONAL")
        if review_mode == "PERSONAL":
            if (not personal_owner or personal_owner != personal_owner.strip() or len(personal_owner) > 191
                    or any(ord(char) < 32 or 127 <= ord(char) <= 159 for char in personal_owner)):
                raise ValueError(f"{BATCH_PERSONAL_OWNER} 需指定真实自然人的稳定标识")
        elif personal_owner:
            raise ValueError(f"{BATCH_PERSONAL_OWNER} 只适用于 PERSONAL")
        # 由启动器使用私有配置渲染，覆盖进程环境，避免环境变量意外放宽企业模式。
        environment[BATCH_REVIEW_MODE] = review_mode if write else "ENTERPRISE"
        environment[BATCH_PERSONAL_OWNER] = personal_owner if write else ""
        # 两个能力都依赖持久化写权，且关闭入口时不要求回滚已应用的迁移。
        for feature in ASSISTANT_LOCAL_FEATURES:
            setting = f"ACCEPTANCE_DAILY_{feature}"
            requested = self.values.get(setting, "false")
            if requested not in ("true", "false"):
                raise ValueError(f"{setting} 需明确为 true 或 false")
            environment[f"{setting}_ACTIVE"] = str(write and requested == "true").lower()
        for role in DOMAIN_ACCOUNTS:
            username = role.lower() if write else role.lower() + "_read"
            password_key = f"ACCEPTANCE_{role}_DB_PASSWORD" if write else f"ACCEPTANCE_DAILY_{role}_READ_PASSWORD"
            password = self.values[password_key]
            if not SAFE_SECRET.fullmatch(password):
                raise ValueError("正式应用数据库账号需要专用有效凭据")
            environment[f"ACCEPTANCE_DAILY_{role}_USER"] = username
            environment[f"ACCEPTANCE_DAILY_{role}_PASSWORD"] = password
        return environment

    def assert_configuration(self):
        for config in (*self.config["volumes"].values(), *self.config["networks"].values()):
            if config.get("external") or not config.get("name", "").startswith(self.args.project + "_"):
                raise ValueError("正式环境的网络和存储卷必须归当前项目独立管理")
        services = self.config["services"]
        if services["mysql"].get("ports") or services["mysql"]["labels"].get(MODE_LABEL) != self.mode:
            raise ValueError("正式 MySQL 必须保持专用项目标记且不发布宿主端口")
        for spec in services.values():
            if any(port.get("host_ip") != "127.0.0.1" for port in spec.get("ports", [])):
                raise ValueError("本机入口和管理端口只能绑定 127.0.0.1")
        if self.port("web") != self.web_port:
            raise ValueError("Web 实际端口偏离正式配置")
        for role in ("catalog", "search"):
            if services[role]["environment"].get("BIZATLAS_V2_DIRECTORY_AUTHORITY_ORIGIN") != "http://127.0.0.1:18814":
                raise ValueError("正式目录必须通过同项目回环权威复核当前访问权限")
        web = services["gateway"]["environment"]
        callback = self.origin + "/login/oauth2/code/" + WEB_CLIENT
        if web["BIZATLAS_V2_WEB_ORIGIN"] != self.origin or web["BIZATLAS_V2_WEB_CALLBACK"] != callback:
            raise ValueError("正式 Gateway Origin 与 OIDC 回调必须吻合本机入口")
        if web["BIZATLAS_V2_ISSUER"] != self.issuer():
            raise ValueError("正式 Gateway 的发行者与本地 Keycloak 不一致")
        for role in ("gateway", "catalog", "search", "graph", "resource", "assistant"):
            if services[role]["environment"].get("BIZATLAS_V2_NACOS_NAMESPACE") != self.nacos_identity["namespaceId"]:
                raise ValueError(f"正式服务 {role} 的注册发现命名空间与 Gateway 不符")
        search = services["search"]["environment"]
        if search.get("BIZATLAS_V2_AUTHORITY_ORIGIN") != search["BIZATLAS_V2_DIRECTORY_AUTHORITY_ORIGIN"]:
            raise ValueError("正式搜索读取与写入投影须回读同一知识权威")
        write = self.runtime.get(WRITES) == "true"
        mappings = {"authority": "AUTHORITY", "planning": "PLANNING", "production": "PRODUCTION",
                    "assistant": "ASSISTANT_HISTORY"}
        for role, prefix in mappings.items():
            username = services[role]["environment"][f"BIZATLAS_V2_{prefix}_DB_USER"]
            if username != (role if write else role + "_read"):
                raise ValueError("实际应用账号与所选业务写权模式不符")

    def require_local_context(self):
        context = self.docker("context", "show", capture=True).stdout.decode().strip()
        host = self.docker("context", "inspect", context, "--format", "{{.Endpoints.docker.Host}}",
                           capture=True).stdout.decode().strip()
        endpoint = host if os.environ.get("DOCKER_CONTEXT") else os.environ.get("DOCKER_HOST", host)
        if not endpoint.startswith("unix://"):
            raise ValueError("只支持本机 Docker Unix socket")

    def guarded_services(self):
        owned = super().guarded_services()
        mysql = owned.get("mysql")
        if mysql is not None and mysql["Config"]["Labels"].get(MODE_LABEL) != self.mode:
            raise ValueError("MySQL 容器环境标记不匹配")
        for role, container in owned.items():
            expected = {self.config["volumes"][mount["source"]]["name"] for mount in
                        self.config["services"][role].get("volumes", []) if mount["type"] == "volume"}
            actual = {mount["Name"] for mount in container["Mounts"] if mount["Type"] == "volume"}
            if not expected <= actual:
                raise ValueError("容器挂载的存储卷与当前项目不一致")
        return owned

    def issuer(self):
        return f"http://127.0.0.1:{self.port('keycloak')}/realms/{self.realm}"

    def private_realm_path(self):
        directory = self.assets
        owner = os.geteuid()
        if directory.is_symlink() or not directory.is_dir():
            raise ValueError("Realm 资产目录必须是私有普通目录")
        metadata = directory.stat()
        if metadata.st_uid != owner or stat.S_IMODE(metadata.st_mode) != 0o700:
            raise ValueError("Realm 资产目录须归当前操作者且权限为 0700")
        path = directory / "realm.json"
        if path.is_symlink():
            raise ValueError("Realm 文件不能是符号链接")
        if path.exists():
            metadata = path.stat()
            if not stat.S_ISREG(metadata.st_mode) or metadata.st_uid != owner or (
                    stat.S_IMODE(metadata.st_mode) not in (0o600, 0o644)):
                raise ValueError("Realm 文件需要当前操作者控制的 0600 或 0644 普通文件")
        return path

    def prepare_realm(self):
        # 文件单独挂载给 Keycloak UID 1000。宿主上的 0700 目录保护含凭据的 Realm。
        document = json.dumps(realm_document(self.origin, self.values), ensure_ascii=False, indent=2) + "\n"
        path = self.private_realm_path()
        try:
            with path.open("x") as target:
                target.write(document)
        except FileExistsError:
            if path.read_text(encoding="utf-8") != document:
                raise ValueError("Realm 输入已存在且有差异，请使用新的私有候选目录") from None
        path.chmod(0o644)
        self.receipt("realm", {"createdOrMatched": True, "scope": self.mode, "webOrigin": self.origin,
                               "realm": self.realm, "sha256": ACCEPTANCE["digest"](path)})

    def require_assets(self):
        super().require_assets()
        path = self.private_realm_path()
        if stat.S_IMODE(path.stat().st_mode) != 0o644:
            raise ValueError("Realm 直挂文件需要通过 prepare-realm 设定 Keycloak 可读权限")
        if json.loads(path.read_text(encoding="utf-8")) != realm_document(self.origin, self.values):
            raise ValueError("正式 Realm 必须来自当前配置的空用户候选和专用技术客户端")

    def verify_frozen_assets(self, receipt):
        super().verify_frozen_assets(receipt)
        root = RUNTIME.parent.parent
        scope = receipt["configurationAndSnapshotSha256"]
        paths = [RUNTIME / name for name in ("formal-runtime.py", "formal_identity.py", "formal_scheduler.py",
                                             "linux-acceptance.py", "disable-formal-identity.py")]
        paths.extend(path for path in (RUNTIME / "acceptance").iterdir() if path.is_file())
        paths.extend(RUNTIME.parent.glob("*/migrations/*.sql"))
        for path in paths:
            relative = path.relative_to(root).as_posix()
            if scope.get(relative) != ACCEPTANCE["digest"](path):
                raise ValueError(f"正式启动器、服务支持文件或迁移版本偏离冻结制品：{relative}")

    def mysql(self, sql):
        return self.compose("exec", "-T", "mysql", "sh", "-ec",
                            'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot -B -N --default-character-set=utf8mb4 bizatlas_v2_xxl_job',
                            data=sql.encode(), capture=True, quiet_errors=True).stdout.decode()

    def configure(self):
        self.require_db_writable()
        super().configure()
        statements = []
        for role, schema in DOMAIN_ACCOUNTS.items():
            user = f"'{role.lower()}_read'@'%'"
            password = self.values[f"ACCEPTANCE_DAILY_{role}_READ_PASSWORD"]
            if not SAFE_SECRET.fullmatch(password):
                raise ValueError("受控启动使用的只读账号凭据无效")
            # 初始化时业务停机。重跑显式收回任何遗留授权，禁止只读档继承语义外权力。
            statements.extend((f"CREATE USER IF NOT EXISTS {user} IDENTIFIED BY '{password}';",
                               f"ALTER USER {user} IDENTIFIED BY '{password}';",
                               f"REVOKE ALL PRIVILEGES, GRANT OPTION FROM {user};",
                               f"GRANT SELECT ON `{schema}`.* TO {user};"))
        self.mysql("\n".join(statements))
        self.receipt("project-readers", {"passed": True, "schemas": sorted(DOMAIN_ACCOUNTS.values())})

    def status(self):
        owners = self.guarded_services()
        source_phase = None
        if self.formal and self.source_fence.exists():
            source_phase = json.loads(private_text(self.source_fence)).get("phase")
        self.receipt("status", {"project": self.args.project, "webOrigin": self.origin, "issuer": self.issuer(),
                                "sourceWritePhase": source_phase,
                                "writeConfigured": self.runtime.get(WRITES) == "true",
                                "dbFencedByRuntime": self.runtime.get(FENCE) == "true",
                                "services": {role: {"state": info["State"]["Status"],
                                                    "health": info["State"].get("Health", {}).get("Status"),
                                                    "oomKilled": info["State"]["OOMKilled"]}
                                             for role, info in owners.items()}})

    def stop(self):
        self.guarded_services()
        self.compose("stop", "--timeout", "45", timeout=150)

    def restart(self):
        # 重启保持原写权和发布状态。受控验收不因重启提前占用 15173。
        # 新工作树可能已经带下一版迁移，先核对原冻结制品再停止现有服务。
        self.require_assets()
        self.require_images()
        self.preflight(require_pass=True)
        # 分批发布的回执可能只覆盖局部切换。完整启动所需的交接证据必须在停机前可用。
        if self.formal and self.runtime.get(WRITES) == "true":
            source = self.source_state("handed-off")
            if not source.get("v2WriteActivationVerifiedAt"):
                raise ValueError("首次正式启写尚未确认，请沿同一窗口执行 enable-writes")
            handoff = self.checked_write_handoff(source)
            self.require_identity_receipt()
            if "mysql" in self.running_services() and self.target_database_uuid() != handoff["targetDatabaseUuid"]:
                raise ValueError("预检与当前 V2 MySQL 实例不一致")
        if self.runtime.get(WRITES) == "true" and "mysql" in self.running_services():
            self.check_reconciliation_head()
        published = "web" in self.running_services()
        self.stop()
        if self.runtime.get(WRITES) == "true":
            self.up()
        else:
            self.up_controlled()
            if published:
                self.publish_web()

    def require_db_writable(self):
        if self.runtime.get(FENCE) == "true" or self.mysql("SELECT @@GLOBAL.super_read_only;").strip() != "0":
            raise ValueError("当前数据库持久写栅栏仍生效")

    def up_identity(self):
        self.preflight(require_pass=True, services=("keycloak",))
        self.require_assets()
        self.require_images()
        self.require_db_writable()
        self.compose("up", "-d", "--pull", "never", "--wait", "--wait-timeout", "300", "keycloak", timeout=330)
        self.require_issuer()

    def require_identity_window(self):
        required = {"mysql", "keycloak"}
        running = self.running_services()
        if not required <= running <= set(self.infra) | {"keycloak"}:
            raise ValueError("身份处理只可在专用 MySQL 与 Keycloak 窗口执行")
        self.require_assets()
        self.require_images()
        self.require_issuer()
        self.require_db_writable()
        return self.port("keycloak")

    def identity_bearer(self):
        if self.args.identity_bearer_file is None:
            raise ValueError("身份处理需要 --identity-bearer-file")
        bearer = private_text(self.args.identity_bearer_file).strip()
        if not re.fullmatch(r"[A-Za-z0-9_.-]{40,16384}", bearer):
            raise ValueError("需要有效的 Keycloak Admin API 短期凭据")
        return bearer

    def grant_worker_roles(self):
        port, bearer = self.require_identity_window(), self.identity_bearer()
        root = f"/admin/realms/{self.realm}"

        def call(path, method="GET", document=None):
            payload = None if document is None else json.dumps(document).encode()
            raw = ACCEPTANCE["local_http"](port, root + path, method, payload,
                                           {"Authorization": f"Bearer {bearer}", "Content-Type": "application/json"})
            return json.loads(raw) if raw else None

        for client_id, (secret_key, role, scopes) in self.workers.items():
            clients = call("/clients?" + urlencode({"clientId": client_id}))
            if client_id in BATCH_WORKERS:
                # 既有 Realm 首次接入独立目录及媒体客户端时增量登记，保留原客户端及角色映射。
                known_roles = {value["name"] for value in call("/roles")}
                if role not in known_roles:
                    call("/roles", "POST", {"name": role})
                role_record = call("/roles/" + role)
                scope_records = {value["name"]: value["id"] for value in call("/client-scopes")}
                for scope in sorted(scopes):
                    mapping = "/client-scopes/" + quote(scope_records[scope], safe="") + "/scope-mappings/realm"
                    if role not in {value["name"] for value in call(mapping)}:
                        call(mapping, "POST", [role_record])
                if not clients:
                    call("/clients", "POST", client(client_id, self.values[secret_key], scopes))
                    clients = call("/clients?" + urlencode({"clientId": client_id}))
            if len(clients) != 1 or clients[0].get("clientId") != client_id or not clients[0].get("serviceAccountsEnabled"):
                raise ValueError("Realm 缺少已登记的唯一技术客户端")
            user = call("/clients/" + quote(clients[0]["id"], safe="") + "/service-account-user")
            if user.get("username") != "service-account-" + client_id:
                raise ValueError("技术客户端关联的用户不匹配")
            role_mapping = "/users/" + quote(user["id"], safe="") + "/role-mappings/realm"
            assigned = {value["name"] for value in call(role_mapping)}
            if role not in assigned:
                call(role_mapping, "POST", [call("/roles/" + role)])
            if role not in {value["name"] for value in call(role_mapping + "/composite")}:
                raise RuntimeError("未读到唯一技术角色")
        self.receipt("worker-roles", {"passed": True, "clients": sorted(self.workers)})

    def bind_identities(self):
        port, bearer = self.require_identity_window(), self.identity_bearer()
        if self.args.approved_accounts is None:
            raise ValueError("身份绑定需要 --approved-accounts")
        source = self.args.approved_accounts
        accounts = approved_accounts(source, self.issuer(), formal=self.formal)
        workers = checked_subjects(ACCEPTANCE["local_http"], port, bearer, accounts, self.workers)
        self.mysql(binding_sql(self.issuer(), accounts, workers, formal=self.formal))
        payload = {"passed": True, "project": self.args.project, "issuer": self.issuer(),
                   "approvedSha256": ACCEPTANCE["digest"](source), "interactiveAccounts": len(accounts),
                   "technicalAccounts": len(workers), "candidateSha256": ACCEPTANCE["digest"](self.freeze_manifest)}
        self.save_json(self.identity_receipt, payload)
        self.receipt("identity-bindings", payload)

    def require_identity_receipt(self):
        identity = json.loads(private_text(self.identity_receipt))
        if (identity.get("passed") is not True or identity.get("project") != self.args.project
                or identity.get("issuer") != self.issuer()
                or identity.get("candidateSha256") != ACCEPTANCE["digest"](self.freeze_manifest)):
            raise ValueError("正式写入需要该候选和发行者的身份对账回执")

    def start_prerequisites(self):
        if not set(self.infra) <= self.running_services():
            self.up_infra()
        self.require_db_writable()
        self.require_identity_receipt()
        self.verify_search_credentials()

    def up_controlled(self):
        if self.runtime.get(WRITES) == "true":
            raise ValueError("正式写权已启用。停写窗口通过 stop-writes 处理")
        self.start_prerequisites()
        stages = ACCEPTANCE["LOCAL_START_GROUPS"][:-1] + (("gateway",),)
        self.preflight(require_pass=True, services=ACCEPTANCE["IDENTITY_AND_SCHEDULER"] + tuple(
            role for stage in stages for role in stage))
        self.require_assets()
        self.require_images()
        self.assert_reader_grants()
        set_daily_schedule(self.mysql, False)
        self.start_identity()
        for stage in stages:
            self.compose("up", "-d", "--pull", "never", "--wait", "--wait-timeout", "300", *stage,
                         timeout=330)
        self.receipt("controlled", {"passed": True, "project": self.args.project,
                                    "writeConfigured": False, "services": sorted(self.running_services())})

    def assert_reader_grants(self):
        for role, schema in DOMAIN_ACCOUNTS.items():
            user = role.lower() + "_read"
            grants = self.mysql(f"SHOW GRANTS FOR '{user}'@'%';").splitlines()
            expected = {f"GRANT USAGE ON *.* TO `{user}`@`%`",
                        f"GRANT SELECT ON `{schema}`.* TO `{user}`@`%`"}
            if set(grants) != expected:
                raise ValueError("受控启动的数据库角色须严格限定为所属域 SELECT")

    def publish_web(self):
        if self.runtime.get(WRITES) == "true":
            raise ValueError("正式 Web 发布步骤只接受受控只读配置")
        if "gateway" not in self.running_services():
            raise ValueError("先在未发布 Web 端口的受控目标启动业务服务")
        self.require_identity_receipt()
        self.assert_reader_grants()
        self.preflight(require_pass=True, services=("web",))
        self.require_assets()
        self.require_images()
        self.compose("up", "-d", "--no-deps", "--pull", "never", "--wait", "--wait-timeout", "120", "web",
                     timeout=150)
        self.wait_http("web", "/healthz")
        self.health()
        self.receipt("web-published", {"project": self.args.project, "origin": self.origin, "writeConfigured": False})

    @staticmethod
    def save_json(path, payload):
        ACCEPTANCE["durable_text"](path, json.dumps(payload, ensure_ascii=False, indent=2, sort_keys=True) + "\n")

    def source_state(self, *phases):
        if self.source_fence.lstat().st_uid != os.geteuid():
            raise ValueError("V1 停写回执必须归当前操作者")
        source = json.loads(private_text(self.source_fence))
        bundle = Path(source["bundle"])
        snapshot = source["snapshot"]
        if (source["phase"] not in phases or bundle.parent != self.source_fence.parent
                or not bundle.name.startswith("v2-cutover-") or Path(snapshot).name != snapshot
                or not snapshot.endswith("-snapshot.json")
                or not all(ACCEPTANCE["HEX"].fullmatch(source[name])
                           for name in ("captureSha256", "snapshotSha256"))):
            raise ValueError("V1 窗口阶段、封存摘要或最终快照不符")
        return source

    def web_publication(self, path):
        if path.is_symlink() or path.resolve().parent != self.private:
            raise ValueError("只读入口回执须位于当前项目私有证据目录")
        web = json.loads(private_text(path))
        if (web.get("project") != self.args.project or web.get("origin") != self.origin
                or web.get("writeConfigured") is not False):
            raise ValueError("只读入口回执与当前目标不符")
        return ACCEPTANCE["digest"](path)

    def check_controlled_writes(self):
        self.check_reconciliation_head()
        self.require_identity_receipt()
        self.require_db_writable()
        self.assert_reader_grants()
        self.wait_http("web", "/healthz", attempts=1)
        self.health()
        self.preflight(require_pass=True)

    def target_database_uuid(self):
        value = self.mysql("SELECT @@server_uuid;").strip()
        if not re.fullmatch(r"[a-fA-F0-9]{8}(?:-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}", value):
            raise ValueError("V2 MySQL 实例身份无效")
        return value

    def migration_proof(self, path, source, target_uuid):
        if path.is_symlink() or path.resolve().parent != self.private or path.lstat().st_uid != os.geteuid():
            raise ValueError("正向对账回执须位于当前项目的私有证据目录")
        record = json.loads(private_text(path))
        if (record.get("project") != self.args.project or record.get("status") != "pass"
                or record.get("action") not in {"init-r81", "catch-up", "verify-final"}
                or record.get("verifiedTables") != FORMAL_MIGRATION_TABLES
                or record.get("v1SnapshotSha256") != source["snapshotSha256"]
                or record.get("sourceDatabaseUuid") != source["sourceDatabaseUuid"]
                or record.get("targetDatabaseUuid") != target_uuid or target_uuid == source["sourceDatabaseUuid"]):
            raise ValueError("正向对账必须证明最终 V1 快照和当前 V2 MySQL 的 61 表已通过")
        return ACCEPTANCE["digest"](path)

    def precheck_writes(self):
        if (not self.formal or self.runtime.get(WRITES) == "true"
                or self.args.web_receipt is None or self.args.migration_receipt is None):
            raise ValueError("正式只读窗口须提交 --web-receipt 和 --migration-receipt")
        with V1_SOURCE["owned_lock"](self.source_lock):
            source = self.source_state("fenced", "handoff-ready")
            web = self.args.web_receipt
            web_digest = self.web_publication(web)
            self.check_controlled_writes()
            target_uuid = self.target_database_uuid()
            migration = self.args.migration_receipt
            migration_digest = self.migration_proof(migration, source, target_uuid)
            V1_SOURCE["verify_live_fence"](source)
            payload = {
                "schemaVersion": V1_SOURCE["WRITE_PRECHECK_VERSION"], "passed": True,
                "project": self.args.project, "origin": self.origin,
                "writeConfigured": False, "sourceCaptureSha256": source["captureSha256"],
                "sourceSnapshotSha256": source["snapshotSha256"], "webReceipt": web.name,
                "webReceiptSha256": web_digest, "candidateSha256": ACCEPTANCE["digest"](self.freeze_manifest),
                "identityReceiptSha256": ACCEPTANCE["digest"](self.identity_receipt),
                "sourceDatabaseUuid": source["sourceDatabaseUuid"], "targetDatabaseUuid": target_uuid,
                "migrationReceipt": migration.name, "migrationReceiptSha256": migration_digest,
            }
            if source["phase"] == "handoff-ready":
                if self.checked_write_handoff(source) != payload:
                    raise ValueError("已准备写权的预检已变化，请先核对或解除原交接")
            else:
                self.save_json(self.write_precheck, payload)
            print(self.write_precheck, flush=True)

    def checked_write_handoff(self, source):
        receipt = json.loads(private_text(self.write_precheck))
        name = receipt["webReceipt"]
        migration = receipt["migrationReceipt"]
        if (Path(name).name != name or Path(migration).name != migration
                or receipt.get("schemaVersion") != V1_SOURCE["WRITE_PRECHECK_VERSION"] or receipt.get("passed") is not True
                or receipt.get("project") != self.args.project or receipt.get("origin") != self.origin
                or receipt.get("writeConfigured") is not False
                or source["precheckSha256"] != ACCEPTANCE["digest"](self.write_precheck)
                or receipt["sourceCaptureSha256"] != source["captureSha256"]
                or receipt["sourceSnapshotSha256"] != source["snapshotSha256"]
                or receipt["sourceDatabaseUuid"] != source["sourceDatabaseUuid"]
                or receipt["webReceiptSha256"] != source["webReceiptSha256"]
                or receipt["webReceiptSha256"] != self.web_publication(self.private / name)
                or receipt["candidateSha256"] != ACCEPTANCE["digest"](self.freeze_manifest)
                or receipt["identityReceiptSha256"] != ACCEPTANCE["digest"](self.identity_receipt)
                or receipt["migrationReceiptSha256"] != self.migration_proof(
                    self.private / migration, source, receipt["targetDatabaseUuid"])):
            raise ValueError("V1 最终快照、V2 候选或只读预检的交接回执不一致")
        return receipt

    def enable_writes(self):
        if self.formal:
            with V1_SOURCE["owned_lock"](self.source_lock):
                source = self.source_state("handoff-ready", "handed-off")
                receipt = self.checked_write_handoff(source)
                if self.runtime.get(WRITES) != "true":
                    self.check_controlled_writes()
                if self.target_database_uuid() != receipt["targetDatabaseUuid"]:
                    raise ValueError("预检与当前 V2 MySQL 实例不一致")
                verified = source["phase"] == "handed-off" and bool(source.get("v2WriteActivationVerifiedAt"))
                if not verified:
                    V1_SOURCE["verify_live_fence"](source)
                if source["phase"] == "handoff-ready":
                    if self.runtime.get(WRITES) == "true":
                        raise ValueError("正式写权状态先于 V1 交接，须先停写核查")
                    # 先持久交接，后启用业务写账号。启用中断时，下一次须重新确认源仍停写。
                    source |= {"phase": "handed-off", "v2WriteArmedAt": V1_SOURCE["now"]()}
                    self.save_json(self.source_fence, source)
                self.activate_target_writes()
                if not verified:
                    self.save_json(self.source_fence, source | {"v2WriteActivationVerifiedAt": V1_SOURCE["now"]()})
        elif self.runtime.get(WRITES) == "true":
            self.activate_target_writes()
        else:
            self.check_controlled_writes()
            self.activate_target_writes()

    def check_reconciliation_head(self):
        # 对账视图单独随获批迁移安装，普通启动只用执行器身份验证，禁止隐式扩大权限。
        sql = """SELECT manifest_id,release_no,event_id,batch_sha,search_sha,expected_cards,
                        policy_epoch,head_epoch,verified_components
                 FROM bizatlas_v2_governance_sandbox_acceptance.reconciliation_head LIMIT 2;"""
        result = self.compose("exec", "-T", "mysql", "sh", "-ec",
                              'MYSQL_PWD="$ACCEPTANCE_RECONCILIATION_DB_PASSWORD" exec mysql -ureconciliation -B -N',
                              data=sql.encode(), capture=True, quiet_errors=True)
        if len(result.stdout.splitlines()) != 1:
            raise ValueError("对账账号未读到唯一有效发行，请核对发行指针与专用视图")

    def activate_target_writes(self):
        self.check_reconciliation_head()
        if self.runtime.get(WRITES) != "true":
            self.save_runtime({WRITES: "true"})
        try:
            self.load()
            self.up(first_activation=True)
            jobs = set_daily_schedule(self.mysql, True)
        except (OSError, ValueError, RuntimeError, KeyError, subprocess.SubprocessError, URLError):
            # 部分服务可能已经可写。安全保留数据库和后续对账所需的数据。
            self.stop_writes()
            raise
        self.receipt("write-profile", {"project": self.args.project, "writeConfigured": True})
        self.receipt("daily-schedule", {"project": self.args.project, "jobs": jobs})

    def up(self, *, first_activation=False):
        if self.runtime.get(WRITES) != "true":
            raise ValueError("已启用的日常环境用 up 恢复，首次受控启动使用 up-controlled")
        handoff = None
        if self.formal:
            source = self.source_state("handed-off")
            if not first_activation and not source.get("v2WriteActivationVerifiedAt"):
                raise ValueError("首次正式启写尚未确认，请沿同一窗口执行 enable-writes")
            handoff = self.checked_write_handoff(source)
        self.start_prerequisites()
        if handoff is not None and self.target_database_uuid() != handoff["targetDatabaseUuid"]:
            raise ValueError("预检与当前 V2 MySQL 实例不一致")
        if not first_activation:
            self.check_reconciliation_head()
        super().up()

    def health(self):
        super().health()
        self.verify_search_credentials()

    def verify_search_credentials(self):
        self.verify_index_key(self.runtime[KEY_NAMES[0]], "read")
        self.verify_index_key(self.runtime[KEY_NAMES[1]], "projection")

    def stop_writes(self):
        processes_stopped = False
        try:
            self.save_runtime({WRITES: "false"})
            if self.mysql("SELECT @@GLOBAL.super_read_only;").strip() == "0":
                jobs = set_daily_schedule(self.mysql, False)
                self.receipt("daily-schedule", {"project": self.args.project, "jobs": jobs})
        finally:
            try:
                super().stop_writes()
                processes_stopped = True
            finally:
                # Compose 停机失败时仍尝试持久停库。只有两项完成才能回报允许进入备份核查。
                self.mysql("SET PERSIST super_read_only=ON;")
                if self.mysql("SELECT @@GLOBAL.super_read_only;").strip() != "1":
                    raise RuntimeError("不能确认 MySQL 持久写栅栏")
                persisted = self.mysql("SELECT VARIABLE_VALUE FROM performance_schema.persisted_variables "
                                       "WHERE VARIABLE_NAME='super_read_only';").strip()
                if persisted != "ON":
                    raise RuntimeError("MySQL 写栅栏未登记为重启后生效")
                self.save_runtime({FENCE: "true"})
                self.receipt("write-fence", {"project": self.args.project, "superReadOnly": True,
                                             "processesStopped": processes_stopped, "backupReady": processes_stopped})

    def unlock_db(self):
        running = self.running_services()
        if "mysql" not in running or running - set(self.infra):
            raise ValueError("只能在写入进程退出后解除数据库栅栏")
        self.mysql("SET PERSIST super_read_only=OFF; SET PERSIST read_only=OFF;")
        if self.mysql("SELECT @@GLOBAL.super_read_only,@@GLOBAL.read_only;").strip() != "0\t0":
            raise RuntimeError("不能确认数据库已解锁")
        self.save_runtime({FENCE: "false"})
        self.receipt("write-fence", {"project": self.args.project, "superReadOnly": False})

    def get_index_key(self, name, privileges, names):
        suffix = name.removeprefix("bizatlas-acceptance-")
        result = self.es("/_security/api_key", "POST", {
            "name": f"{self.args.project}-{suffix}", "expiration": KEY_LIFETIME,
            "role_descriptors": {"daily": {"indices": [{"names": names, "privileges": privileges}]}},
        })
        return result["encoded"]

    def revoke_index_keys(self, keys):
        ids = [base64.b64decode(encoded, validate=True).decode().partition(":")[0] for encoded in keys]
        if not ids or any(not key_id for key_id in ids):
            raise ValueError("待撤销的索引凭据格式无效")
        result = self.es("/_security/api_key", "DELETE", {"ids": ids})
        if result.get("error_count") != 0:
            raise RuntimeError("索引旧凭据尚未确认撤销")

    def verify_index_key(self, secret, consumer):
        headers = {"Authorization": f"ApiKey {secret}"}
        result = json.loads(ACCEPTANCE["local_http"](self.port("elasticsearch"), "/_security/_authenticate",
                                                    headers=headers))
        name = result.get("api_key", {}).get("name", "")
        if result.get("authentication_type") != "api_key" or name != f"{self.args.project}-{consumer}":
            raise ValueError("索引凭据不是由当前正式项目签发")

    def rotate_search_keys(self):
        self.require_assets()
        self.require_images()
        old = {name: self.runtime[name] for name in KEY_NAMES}
        projections = self.prepare_projection_indices()
        active = sorted(self.running_services().intersection({"search", "projection-reconciliation"}))
        replacements = {}

        def apply(values):
            self.save_runtime(values)
            if active:
                self.compose("up", "-d", "--no-deps", "--pull", "never", "--wait", "--wait-timeout", "180",
                             *active, timeout=210)

        try:
            replacements[KEY_NAMES[0]] = self.get_index_key("bizatlas-acceptance-read", ["read", "view_index_metadata"],
                                                           [*self.index_patterns, *projections])
            replacements[KEY_NAMES[1]] = self.get_index_key("bizatlas-acceptance-projection", ["read", "write"], projections)
            self.verify_index_key(replacements[KEY_NAMES[0]], "read")
            self.verify_index_key(replacements[KEY_NAMES[1]], "projection")
            apply(replacements)
        except (OSError, ValueError, RuntimeError, subprocess.SubprocessError, URLError):
            if any(self.runtime.get(name) == value for name, value in replacements.items()):
                apply(old)
            if replacements:
                self.revoke_index_keys(replacements.values())
            raise
        self.revoke_index_keys(old.values())
        self.receipt("search-key-rotation", {"passed": True, "keyLifetime": KEY_LIFETIME, "services": active})


def main():
    if sys.version_info < (3, 11):
        print("正式运行工具使用 Python 3.11 或更高版本", file=sys.stderr)
        return 1
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--env-file", type=Path, required=True)
    parser.add_argument("--project", required=True, type=lambda name: name if PROJECT.fullmatch(name) else parser.error(
        "项目名须为 bizatlas-v2-formal 或 bizatlas-v2-cutover-<后缀>"))
    parser.add_argument("--evidence-dir", type=Path, required=True)
    parser.add_argument("--candidate-dir", type=Path)
    parser.add_argument("--rocketmq-dist", type=Path)
    parser.add_argument("--smartcn-dist", type=Path)
    parser.add_argument("--reuse-dependencies", action="store_true")
    parser.add_argument("--approved-accounts", type=Path)
    parser.add_argument("--identity-bearer-file", type=Path)
    parser.add_argument("--web-receipt", type=Path, help="正式只读 Web 发布的私有回执")
    parser.add_argument("--migration-receipt", type=Path, help="对应该最终快照的正式正迁或追平回执")
    parser.add_argument("action", choices=ACTIONS)
    args = parser.parse_args()
    args.profile = "local"
    args.supplement = []
    os.umask(0o077)
    for name in tuple(os.environ):
        if name.startswith(("ACCEPTANCE_", "COMPOSE_")):
            os.environ.pop(name)
    try:
        with project_lock(args.project):
            window = FormalWindow(args)
            if args.action == "prepare-realm":
                window.prepare_realm()
                return 0
            window.require_local_context()
            window.load()
            if args.action in ("plan", "preflight"):
                return 0 if window.preflight(static=args.action == "plan") else 1
            getattr(window, args.action.replace("-", "_"))()
    except (OSError, RuntimeError, ValueError, KeyError, subprocess.SubprocessError, URLError) as failure:
        if isinstance(failure, subprocess.SubprocessError):
            # 子进程的命令和输出可能携带机密，只显示退出状态。
            print(f"正式运行子命令失败 · {type(failure).__name__}", file=sys.stderr)
        elif isinstance(failure, KeyError):
            print("正式运行配置缺少必要字段", file=sys.stderr)
        else:
            print(str(failure), file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
