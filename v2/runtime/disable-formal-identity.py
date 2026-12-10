"""停用正式或隔离预演中的单个互动主体，保留已提交的业务停用结果供重试。"""

import argparse
import fcntl
import hashlib
import json
import os
from pathlib import Path
import runpy
import subprocess
import sys

from formal_identity import BUSINESS_SCHEMAS, REALM, SUBJECT, binary

RUNTIME = runpy.run_path(str(Path(__file__).with_name("formal-runtime.py")))
AUTHORITY = BUSINESS_SCHEMAS[0]
ROLE_MANAGER = "manager"
MAX_ADMINISTRATORS = 200


def interactive_identity(user, subject, login):
    if (user.get("id") != subject or user.get("username") != login or user.get("serviceAccountClientId")
            or login.lower().startswith(("service-account-", "acceptance-"))):
        raise ValueError("只允许停用与原账号精确匹配的交互主体")


class RealmAdmin:
    """通过当前发行者的回环管理接口确认绑定并撤销登录会话。"""

    def __init__(self, port, bearer):
        self.port = port
        self.headers = {"Authorization": f"Bearer {bearer}", "Content-Type": "application/json"}

    def request(self, path, method="GET", content=None):
        result = RUNTIME["ACCEPTANCE"]["local_http"](
            self.port, f"/admin/realms/{REALM}{path}", method,
            None if content is None else json.dumps(content).encode(), self.headers,
        )
        return json.loads(result) if result else None

    def user(self, subject):
        return self.request(f"/users/{subject}")

    def is_current_manager(self, subject, login):
        user = self.user(subject)
        interactive_identity(user, subject, login)
        if user.get("enabled") is not True:
            return False
        roles = self.request(f"/users/{subject}/role-mappings/realm/composite")
        return any(role["name"] == ROLE_MANAGER for role in roles)

    def disable_login(self, subject, login):
        user = self.user(subject)
        interactive_identity(user, subject, login)
        if user.get("enabled") is not False:
            self.request(f"/users/{subject}", "PUT", {"enabled": False})
        observed = self.user(subject)
        interactive_identity(observed, subject, login)
        if observed.get("enabled") is not False:
            raise ValueError("Keycloak 未确认禁止该主体登录")

    def logout(self, subject):
        self.request(f"/users/{subject}/logout", "POST")
        if self.request(f"/users/{subject}/sessions") != []:
            raise ValueError("Keycloak 仍有该主体的活动会话")


def guarded_workspaces(account_id):
    # 参考空间必须始终可管。其他空间只检查被停用者当前能够管理的范围。
    return (f"w.workspace_key='reference' OR (w.space_type='TEAM' AND EXISTS (SELECT 1 "
            f"FROM {AUTHORITY}.workspace_grant own WHERE own.workspace_id=w.id AND own.account_id={account_id} "
            "AND own.role_code='ADMIN' AND own.domain_code='*'))")


def current_admin_binding(issuer, account_id):
    return (f"FROM {AUTHORITY}.workspace_grant g JOIN {AUTHORITY}.account a ON a.id=g.account_id "
            f"JOIN {AUTHORITY}.external_identity_binding b ON b.account_id=a.id AND b.issuer={binary(issuer)} "
            "WHERE g.role_code='ADMIN' AND g.domain_code='*' "
            f"AND a.id<>{account_id} AND a.status='ACTIVE' AND b.state='ACTIVE' "
            "AND a.login_key NOT LIKE 'service-account-%' AND a.login_key NOT LIKE 'acceptance-%'")


def operational_managers(mysql, admin, issuer, account_id):
    rows = mysql(f"SELECT DISTINCT HEX(b.subject),HEX(a.login_key) {current_admin_binding(issuer, account_id)} "
                 f"AND EXISTS (SELECT 1 FROM {AUTHORITY}.workspace w WHERE w.id=g.workspace_id "
                 f"AND ({guarded_workspaces(account_id)})) LIMIT {MAX_ADMINISTRATORS + 1};")
    if len(rows.splitlines()) > MAX_ADMINISTRATORS:
        raise ValueError("当前管理身份数超过单次安全校验范围")
    managers = []
    for row in rows.splitlines():
        subject, login = (bytes.fromhex(part).decode("utf-8") for part in row.split("\t"))
        if SUBJECT.fullmatch(subject) and admin.is_current_manager(subject, login):
            managers.append(subject)
    if not managers:
        raise ValueError("停用前需要至少一个仍可登录的其他管理账号")
    return managers


def disable_bindings_sql(issuer, subject, account_id, login, managers):
    authority_issuer = binary(issuer)
    expected_identity = f"issuer={authority_issuer} AND subject={binary(subject)} AND account_id={account_id}"
    reviewed_subjects = ",".join(map(binary, managers))
    statements = [
        "CREATE TEMPORARY TABLE identity_disable_guard (valid BOOL NOT NULL COMMENT '停用安全条件'"
        " CHECK(valid=1)) ENGINE=InnoDB COMMENT='三业务域停用事务断言';",
        "SET TRANSACTION ISOLATION LEVEL READ COMMITTED;",
        "START TRANSACTION;",
    ]

    def verify(test):
        statements.append(f"INSERT INTO identity_disable_guard (valid) VALUES (IF(({test}),1,0));")

    # 沿现有 policy_clock 加锁顺序，成员变更后的权威读不会继续使用旧策略修订。
    for schema in BUSINESS_SCHEMAS:
        statements.extend(("SET @epoch=NULL;",
                           f"SELECT epoch INTO @epoch FROM {schema}.policy_clock WHERE id=1 FOR UPDATE;"))
        verify("@epoch IS NOT NULL")
        verify(f"EXISTS (SELECT 1 FROM {schema}.account WHERE id={account_id} AND BINARY login_key={binary(login)})")
        verify(f"EXISTS (SELECT 1 FROM {schema}.external_identity_binding WHERE {expected_identity})")
    verify(f"EXISTS (SELECT 1 FROM {AUTHORITY}.workspace WHERE workspace_key='reference')")
    verify(f"NOT EXISTS (SELECT 1 FROM {AUTHORITY}.workspace w WHERE ({guarded_workspaces(account_id)}) "
           f"AND NOT EXISTS (SELECT 1 {current_admin_binding(issuer, account_id)} "
           f"AND g.workspace_id=w.id AND b.subject IN ({reviewed_subjects})))")

    changes = []
    for position, schema in enumerate(BUSINESS_SCHEMAS):
        changed = f"@changed_{position}"
        changes.append(changed)
        statements.extend((f"UPDATE {schema}.external_identity_binding SET state='DISABLED' "
                           f"WHERE {expected_identity} AND state='ACTIVE';",
                           f"SET {changed}=ROW_COUNT();",
                           f"UPDATE {schema}.policy_clock SET epoch=epoch+1,updated_at=CURRENT_TIMESTAMP(6) "
                           f"WHERE id=1 AND {changed}=1;"))
        verify(f"EXISTS (SELECT 1 FROM {schema}.external_identity_binding WHERE {expected_identity} AND state='DISABLED')")
    statements.extend(("COMMIT;", "SELECT " + ",".join(changes) + ";"))
    return "\n".join(statements)


def disable(window, admin, account_id, login, subject):
    issuer = window.issuer()
    target = admin.user(subject)
    interactive_identity(target, subject, login)
    managers = operational_managers(window.mysql, admin, issuer, account_id)
    changes = window.mysql(disable_bindings_sql(issuer, subject, account_id, login, managers)).strip().split("\t")
    if len(changes) != len(BUSINESS_SCHEMAS) or any(change not in ("0", "1") for change in changes):
        raise RuntimeError("业务域停用回执未知，使用同一参数重新核对")
    key = hashlib.sha256(f"{issuer}\0{subject}\0{account_id}".encode()).hexdigest()
    receipt = {"project": window.args.project, "identitySha256": key, "businessBindingsDisabled": True,
               "policyEpochsAdvanced": sum(map(int, changes)), "keycloakLoginDisabled": target.get("enabled") is False,
               "keycloakSessionsCleared": False}
    path = window.private / f"identity-disabled-{key}.json"
    window.save_json(path, receipt)
    print(path, flush=True)
    try:
        admin.disable_login(subject, login)
        receipt["keycloakLoginDisabled"] = True
        window.save_json(path, receipt)
        admin.logout(subject)
        receipt["keycloakSessionsCleared"] = True
        window.save_json(path, receipt)
    except (OSError, ValueError):
        raise RuntimeError("业务域已确认停用。Keycloak 步骤待确认，使用原参数重试。") from None


def main():
    args_parser = argparse.ArgumentParser(description=__doc__)
    args_parser.add_argument("--project", required=True)
    args_parser.add_argument("--env-file", type=Path, required=True)
    args_parser.add_argument("--evidence-dir", type=Path, required=True)
    args_parser.add_argument("--identity-bearer-file", type=Path, required=True)
    args_parser.add_argument("--account-id", type=int, required=True)
    args_parser.add_argument("--login", required=True)
    args_parser.add_argument("--subject", required=True)
    args = args_parser.parse_args()
    if (not RUNTIME["PROJECT"].fullmatch(args.project) or not 0 < args.account_id < 2**64
            or not 1 <= len(args.login) <= 191 or not SUBJECT.fullmatch(args.subject)
            or args.project == RUNTIME["FORMAL_PROJECT"] and args.login.lower().startswith("cutover-probe-")):
        args_parser.error("指定正式或隔离预演项目，以及原业务账号和实际 Keycloak 主体")
    os.umask(0o077)
    for name in tuple(os.environ):
        if name.startswith(("ACCEPTANCE_", "COMPOSE_")):
            os.environ.pop(name)
    args.profile = "local"
    args.supplement = []
    try:
        window = RUNTIME["FormalWindow"](args)
        with (window.private / f"{args.project}.lock").open("a") as lock:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
            window.require_local_context()
            window.load()
            if window.runtime.get(RUNTIME["WRITES"]) != "true" or not {"mysql", "keycloak"} <= window.running_services():
                raise ValueError("身份停用限已启用 V2 写权且数据库及发行者在线的目标")
            window.require_assets()
            window.require_images()
            window.require_identity_receipt()
            window.require_db_writable()
            window.require_issuer()
            if window.formal:
                handoff = window.checked_write_handoff(window.source_state("handed-off"))
                if window.target_database_uuid() != handoff["targetDatabaseUuid"]:
                    raise ValueError("正式身份操作的 MySQL 实例与写权目标不一致")
            admin = RealmAdmin(window.port("keycloak"), window.identity_bearer())
            disable(window, admin, args.account_id, args.login, args.subject)
    except (OSError, ValueError, KeyError, RuntimeError, subprocess.SubprocessError) as failure:
        # HTTP 地址、SQL 和凭据只在对应子操作内使用，失败回执仅返回安全摘要。
        message = str(failure) if isinstance(failure, (ValueError, RuntimeError)) else type(failure).__name__
        args_parser.exit(1, f"身份停用受阻 · {message}\n")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
