"""正式身份发行和旧账号绑定。应用领域权限继续由原账号及授权记录决定。"""

import json
from pathlib import Path
import re
import stat
from urllib.parse import quote, urlencode


REALM = "bizatlas-v2-daily"
WEB_CLIENT = "bizatlas-v2-web"
WORKERS = {
    "bizatlas-v2-search-projection": ("ACCEPTANCE_DAILY_SEARCH_CLIENT_SECRET", "projection-search",
                                      {"knowledge.projection.read"}),
    "bizatlas-v2-graph-projection": ("ACCEPTANCE_DAILY_GRAPH_CLIENT_SECRET", "projection-graph",
                                     {"knowledge.projection.read", "knowledge.graph.rebuild", "knowledge.membership.read"}),
    "bizatlas-v2-reference-rebuild": ("ACCEPTANCE_DAILY_REBUILD_CLIENT_SECRET", "reference-rebuild",
                                     {"knowledge.projection.rebuild"}),
}
BATCH_SETTING = "ACCEPTANCE_DAILY_BATCH_RELEASE"
BATCH_WORKERS = {
    "bizatlas-v2-catalog-projection": ("ACCEPTANCE_DAILY_CATALOG_CLIENT_SECRET", "projection-catalog",
                                       {"knowledge.projection.read"}),
    "bizatlas-v2-resource-projection": ("ACCEPTANCE_DAILY_RESOURCE_CLIENT_SECRET", "projection-resource",
                                        {"knowledge.projection.read"}),
}
BROWSER_ROLES = {
    "reader": {"catalog.read", "knowledge.membership.read", "knowledge.search.read", "resource.reference.read",
               "assistant.explain", "assistant.history.read", "assistant.history.write", "knowledge.assistant.context",
               "knowledge.assistant.history", "planning.read"},
    "author": {"production.draft.read", "production.draft.write", "knowledge.review.read",
               "knowledge.review.submit", "planning.write"},
    "reviewer": {"knowledge.review.read", "knowledge.review.decide"},
    "publisher": {"knowledge.review.read", "knowledge.review.release", "knowledge.review.withdraw"},
    "manager": {"identity.workspace.manage"},
}
BUSINESS_SCHEMAS = ("bizatlas_v2_governance_sandbox_acceptance", "bizatlas_v2_planning_write_acceptance",
                    "bizatlas_v2_production_write_acceptance")
SUBJECT = re.compile(r"[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")
SAFE_SECRET = re.compile(r"[A-Za-z0-9_-]{24,128}")


def callback_uri(web_origin):
    return web_origin + "/login/oauth2/code/" + WEB_CLIENT


def worker_clients(values):
    enabled = values.get(BATCH_SETTING, "false")
    if enabled not in ("true", "false"):
        raise ValueError("探索批次开关需明确为 true 或 false")
    if enabled == "false":
        return WORKERS
    if any(not SAFE_SECRET.fullmatch(values.get(key, "")) for key, _, _ in BATCH_WORKERS.values()):
        raise ValueError("探索批次目录及媒体投影需使用独立技术客户端凭据")
    return WORKERS | BATCH_WORKERS


def realm_document(web_origin, values):
    workers = worker_clients(values)
    clients = [
        client(WEB_CLIENT, values["ACCEPTANCE_WEB_CLIENT_SECRET"], set().union(*BROWSER_ROLES.values()),
               redirect=callback_uri(web_origin), origin=web_origin),
        *(client(client_id, values[key], scopes) for client_id, (key, _, scopes) in workers.items()),
    ]
    if len({entry["secret"] for entry in clients}) != len(clients):
        raise ValueError("浏览器与技术客户端必须使用相互独立的凭据")
    roles = BROWSER_ROLES | {role: scopes for _, role, scopes in workers.values()}
    scope_roles = {}
    for role, scopes in roles.items():
        for scope in sorted(scopes):
            scope_roles.setdefault(scope, []).append(role)
    return {
        "realm": REALM,
        "enabled": True,
        "registrationAllowed": False,
        "resetPasswordAllowed": False,
        "sslRequired": "none",  # 发行者及浏览器始终绑定本机回环。
        "bruteForceProtected": True,
        "accessTokenLifespan": 300,
        "roles": {"realm": [{"name": role} for role in roles]},
        "scopeMappings": [{"clientScope": scope, "roles": owners} for scope, owners in sorted(scope_roles.items())],
        "clientScopes": [
            {"name": "basic", "protocol": "openid-connect", "attributes": {"include.in.token.scope": "false"},
             "protocolMappers": [{"name": "sub", "protocol": "openid-connect", "protocolMapper": "oidc-sub-mapper",
                                  "config": {"access.token.claim": "true", "introspection.token.claim": "true"}}]},
            *({"name": scope, "protocol": "openid-connect", "attributes": {"include.in.token.scope": "true"}}
              for scope in sorted(scope_roles)),
        ],
        "clients": clients,
    }


def client(client_id, secret, scopes, *, redirect=None, origin=None):
    if not SAFE_SECRET.fullmatch(secret):
        raise ValueError("正式 OIDC 凭据需使用独立的 24–128 位安全值")
    browser = redirect is not None
    return {
        "clientId": client_id, "secret": secret, "enabled": True, "protocol": "openid-connect",
        "publicClient": False, "standardFlowEnabled": browser, "directAccessGrantsEnabled": False,
        "implicitFlowEnabled": False, "serviceAccountsEnabled": not browser, "fullScopeAllowed": False,
        "defaultClientScopes": ["basic"], "optionalClientScopes": sorted(scopes),
        "redirectUris": [redirect] if browser else [], "webOrigins": [origin] if browser else [],
        "attributes": {"pkce.code.challenge.method": "S256"} if browser else {},
        "protocolMappers": [
            {"name": "api-audience", "protocol": "openid-connect", "protocolMapper": "oidc-audience-mapper",
             "config": {"included.custom.audience": "bizatlas-v2", "access.token.claim": "true",
                        "id.token.claim": "false"}}
        ],
    }


def private_text(path):
    if path.is_symlink() or not path.is_file() or stat.S_IMODE(path.stat().st_mode) & 0o077:
        raise ValueError("身份批准及凭据文件必须为仅所有者可读的普通文件")
    if path.stat().st_size > 1024 * 1024:
        raise ValueError("身份批准或凭据超过本机迁移窗口上限")
    return path.read_text(encoding="utf-8")


def approved_accounts(path: Path, issuer, *, formal=True):
    result = json.loads(private_text(path))
    if not isinstance(result, dict) or set(result) != {"issuer", "accounts"} or result["issuer"] != issuer:
        raise ValueError("身份批准文件须使用当前目标的精确发行者")
    rows = result["accounts"]
    if not isinstance(rows, list) or not 1 <= len(rows) <= 1000:
        raise ValueError("身份批准必须包含本窗口的正式交互账号")
    wanted = {"accountId", "login", "subject", "roles"}
    denied_logins = ("acceptance-", "service-account-") + (("cutover-probe-",) if formal else ())
    for row in rows:
        if not isinstance(row, dict) or set(row) != wanted or type(row["accountId"]) is not int or not (
                0 < row["accountId"] < 2**64):
            raise ValueError("身份批准须包含原账号 ID、登录名、Keycloak 主体和经批准的角色")
        login, subject, roles = row["login"], row["subject"], row["roles"]
        if not isinstance(login, str) or not 1 <= len(login) <= 191 or login.startswith(denied_logins):
            raise ValueError("身份批准中的原登录名无效")
        if not isinstance(subject, str) or not SUBJECT.fullmatch(subject):
            raise ValueError("Keycloak 主体必须为该发行者的原始 UUID")
        if not isinstance(roles, list) or not all(isinstance(role, str) and role in BROWSER_ROLES for role in roles):
            raise ValueError("交互账号包含未知或技术专用身份角色")
        if len(roles) != len(set(roles)):
            raise ValueError("每个已批准的交互角色必须唯一")
    if any(len({row[key] for row in rows}) != len(rows) for key in ("accountId", "login", "subject")):
        raise ValueError("原账号、登录名和 Keycloak 主体应逐一对应")
    return sorted(rows, key=lambda row: row["accountId"])


def checked_subjects(http, port, bearer, accounts, worker_specs=WORKERS):
    if not re.fullmatch(r"[A-Za-z0-9_.-]{40,16384}", bearer):
        raise ValueError("需要有效的 Keycloak Admin API 短期凭据")
    root = f"/admin/realms/{REALM}"
    headers = {"Authorization": f"Bearer {bearer}", "Accept": "application/json"}

    def get(path):
        return json.loads(http(port, root + path, headers=headers))

    role_names = set(BROWSER_ROLES) | {role for _, role, _ in worker_specs.values()}
    for row in accounts:
        path = "/users/" + row["subject"]
        user = get(path)
        roles = {role["name"] for role in get(path + "/role-mappings/realm/composite")} & role_names
        if user.get("id") != row["subject"] or user.get("username") != row["login"] or user.get("enabled") is not True:
            raise ValueError("发行者中的已启用 Keycloak 主体与批准账号不一致")
        if roles != set(row["roles"]) or user.get("serviceAccountClientId"):
            raise ValueError("Keycloak 实际交互角色与已批准角色不一致")
    workers = {}
    for client_id, (_, role, _) in worker_specs.items():
        clients = get("/clients?" + urlencode({"clientId": client_id}))
        if len(clients) != 1 or clients[0].get("clientId") != client_id or clients[0].get("serviceAccountsEnabled") is not True:
            raise ValueError("实际 Keycloak 投影客户端未就绪")
        user = get("/clients/" + quote(clients[0]["id"], safe="") + "/service-account-user")
        expected = "service-account-" + client_id
        subject = user.get("id", "")
        if not SUBJECT.fullmatch(subject) or user.get("username") != expected or user.get("enabled") is not True:
            raise ValueError("实际 Keycloak 投影技术主体不匹配")
        roles = {item["name"] for item in get(f"/users/{subject}/role-mappings/realm/composite")} & role_names
        if roles != {role}:
            raise ValueError("Keycloak 投影技术主体仅允许已登记的专用角色")
        workers[expected] = subject
    return workers


def binary(value):
    # 所有标识以 UTF-8 字节参数编码，避免受 SQL 文本环境和排序规则影响。
    return "X'" + value.encode("utf-8").hex() + "'"


def binding_sql(issuer, accounts, workers, *, formal=True):
    issuer_sql = binary(issuer)
    ids = ",".join(str(row["accountId"]) for row in accounts)
    statements = [
        "CREATE TEMPORARY TABLE identity_assertion (ok BOOL NOT NULL COMMENT '原账号、绑定及授权核验' "
        "CHECK (ok=1)) ENGINE=InnoDB COMMENT='当前正式身份导入事务断言';",
        "START TRANSACTION;",
    ]

    def confirm(condition):
        statements.append(f"INSERT INTO identity_assertion (ok) VALUES (IF(({condition}),1,0));")

    def bind(table, account, subject):
        binding = f"{table}.external_identity_binding"
        # 精确相同可重入。对重新绑定、停用行和其他发行者显式失败，不将其恢复成启用。
        confirm(f"NOT EXISTS (SELECT 1 FROM {binding} WHERE account_id={account} OR (issuer={issuer_sql}"
                f" AND subject={subject}) HAVING SUM(issuer={issuer_sql} AND subject={subject}"
                f" AND account_id={account} AND state='ACTIVE')<>COUNT(*))")
        statements.append(f"INSERT INTO {binding} (issuer,subject,account_id) SELECT {issuer_sql},{subject},{account}"
                          f" WHERE NOT EXISTS (SELECT 1 FROM {binding} WHERE issuer={issuer_sql} AND subject={subject});")
        confirm(f"EXISTS (SELECT 1 FROM {binding} WHERE issuer={issuer_sql} AND subject={subject}"
                f" AND account_id={account} AND state='ACTIVE')")

    approved_grants = {
        "reader": ("ADMIN", "READER", "EDITOR", "CONTENT_OWNER", "REVIEWER", "PUBLISHER"),
        "author": ("ADMIN", "EDITOR", "CONTENT_OWNER"),
        "reviewer": ("ADMIN", "REVIEWER"),
        "publisher": ("ADMIN", "PUBLISHER"),
        "manager": ("ADMIN",),
    }
    for schema in BUSINESS_SCHEMAS:
        confirm(f"NOT EXISTS (SELECT 1 FROM {schema}.account WHERE status='ACTIVE' AND password_hash IS NOT NULL"
                f" AND id NOT IN ({ids}))")
        fixture_filter = "login_key LIKE 'acceptance-%'"
        if formal:
            fixture_filter += " OR login_key LIKE 'cutover-probe-%'"
        confirm(f"NOT EXISTS (SELECT 1 FROM {schema}.account WHERE {fixture_filter})")
        for row in accounts:
            account = row["accountId"]
            probe = not formal and row["login"].startswith("cutover-probe-")
            password = "" if probe else " AND password_hash IS NOT NULL"
            confirm(f"EXISTS (SELECT 1 FROM {schema}.account WHERE id={account} AND status='ACTIVE'"
                    f"{password} AND BINARY login_key={binary(row['login'])})")
            if schema == BUSINESS_SCHEMAS[0]:
                for role in row["roles"]:
                    role_codes = ",".join(f"'{code}'" for code in approved_grants[role])
                    confirm(f"EXISTS (SELECT 1 FROM {schema}.workspace_grant "
                            f" WHERE account_id={account} AND role_code IN ({role_codes}))")
            bind(schema, str(account), binary(row["subject"]))
    authority = BUSINESS_SCHEMAS[0]
    for login, subject in sorted(workers.items()):
        identity = binary(login)
        account = f"(SELECT id FROM {authority}.account WHERE login_key={identity})"
        statements.append(f"INSERT INTO {authority}.account (login_key,person_key) SELECT {identity},{identity}"
                          f" WHERE NOT EXISTS (SELECT 1 FROM {authority}.account WHERE login_key={identity});")
        confirm(f"EXISTS (SELECT 1 FROM {authority}.account WHERE id={account} AND status='ACTIVE'"
                f" AND person_key={identity} AND password_hash IS NULL)")
        bind(authority, account, binary(subject))
        grants = f"{authority}.workspace_grant"
        workspace = f"(SELECT id FROM {authority}.workspace WHERE workspace_key='reference' AND space_type='REFERENCE')"
        confirm(f"{workspace} IS NOT NULL")
        confirm(f"NOT EXISTS (SELECT 1 FROM {grants} WHERE account_id={account} AND "
                f"(workspace_id<>{workspace} OR role_code<>'READER' OR domain_code<>'*'))")
        statements.append(f"INSERT INTO {grants} (workspace_id,account_id,role_code,domain_code)"
                          f" SELECT {workspace},{account},'READER','*' WHERE NOT EXISTS"
                          f" (SELECT 1 FROM {grants} WHERE workspace_id={workspace} AND account_id={account});")
    statements.append("COMMIT;")
    return "\n".join(statements)
