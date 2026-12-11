"""Exercise default-off team sharing across Gateway, Assistant, Authority and isolated MySQL."""

import argparse
import os
import re
import runpy
import select
import subprocess
import time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from tempfile import TemporaryDirectory
from urllib.parse import urlencode
from uuid import uuid4

HERE = Path(__file__).resolve().parent
FOUNDATION = runpy.run_path(str(HERE / "smoke-foundation.py"))
CONVERSATION = runpy.run_path(str(HERE / "smoke-assistant-memory.py"))
REQUEST = runpy.run_path(str(HERE / "smoke-assistant-personal-memory.py"))["request"]
PERSONAL = "/api/v2/assistant/reference/memory/personal"
TEAM_PATH = "/api/v2/assistant/reference/memory/teams/"
SCOPE = "assistant.history.read assistant.history.write knowledge.assistant.history knowledge.membership.read"


def fixture(db, issuer):
    suffix = uuid4().hex[:8]
    editor, reader, outsider = [role + "-" + suffix for role in ("editor", "reader", "outsider")]
    team, other_team = "ai-team-" + suffix, "ai-other-" + suffix
    db(f"""
        INSERT IGNORE INTO workspace(workspace_key,space_type,name) VALUES ('reference','REFERENCE','构拟参考空间');
        INSERT IGNORE INTO policy_clock(id,epoch) VALUES (1,100);
        UPDATE policy_clock SET epoch=GREATEST(epoch,100) WHERE id=1;
        INSERT INTO workspace(workspace_key,space_type,name) VALUES
            ('{team}','TEAM','构拟目标团队'),('{other_team}','TEAM','构拟独立团队');
        INSERT INTO account(login_key,person_key) VALUES
            ('{editor}','{editor}'),('{reader}','{reader}'),('{outsider}','{outsider}');
        INSERT INTO external_identity_binding(issuer,subject,account_id)
            SELECT 0x{issuer.encode().hex()},CAST(login_key AS BINARY),id FROM account
            WHERE login_key IN ('{editor}','{reader}','{outsider}');
        INSERT INTO workspace_grant(workspace_id,account_id,role_code,domain_code)
            SELECT w.id,a.id,'READER','*' FROM workspace w CROSS JOIN account a
            WHERE w.workspace_key='reference' AND a.login_key IN ('{editor}','{reader}','{outsider}');
        INSERT INTO workspace_grant(workspace_id,account_id,role_code,domain_code)
            SELECT w.id,a.id,
                CASE WHEN a.login_key='{editor}' THEN 'EDITOR' WHEN a.login_key='{reader}' THEN 'READER' ELSE 'REVIEWER' END,
                IF(a.login_key='{outsider}','billing','*')
            FROM workspace w CROSS JOIN account a
            WHERE w.workspace_key IN ('{team}','{other_team}') AND a.login_key IN ('{editor}','{reader}','{outsider}');
        """)
    return editor, reader, outsider, team, other_team


def exercise(port, caller, editor, reader, outsider, team, other_team, revoke_reader):
    team_path = TEAM_PATH + team + "/shares"
    other_path = TEAM_PATH + other_team + "/shares"
    reference_path = TEAM_PATH + "reference/shares"
    source_id = str(uuid4())
    source = PERSONAL + "/" + source_id
    original = {"category": "DECISION", "text": "构拟团队发运审批记忆", "expectedRevision": 0}
    status, _ = caller(port, editor, "PUT", source, original)
    assert status == 200, ("create private source", status)
    assert caller(port, reader, "GET", team_path) == (200, {"entries": [], "nextAfter": None})
    assert caller(port, reader, "GET", reference_path)[0] == 403
    assert caller(port, outsider, "GET", team_path)[0] == 403

    def publish(revision):
        return team_path + "/" + str(uuid4()), urlencode({"memoryId": source_id, "revision": revision})

    share, query = publish(1)
    assert caller(port, reader, "PUT", share + "?" + query)[0] == 403
    assert caller(port, editor, "PUT", share + "?" + query)[0] == 204
    assert caller(port, editor, "PUT", share + "?" + query)[0] == 204
    status, page = caller(port, reader, "GET", team_path)
    assert status == 200 and len(page["entries"]) == 1 and page["nextAfter"] is None
    assert page["entries"][0]["text"] == original["text"] and page["entries"][0]["sourceRevision"] == 1
    assert page["entries"][0]["ownShare"] is False
    assert caller(port, reader, "GET", other_path)[1]["entries"] == []
    duplicate, query = publish(1)
    assert caller(port, editor, "PUT", duplicate + "?" + query)[0] == 409
    assert caller(port, reader, "DELETE", share)[0] == 404
    assert caller(port, editor, "DELETE", share)[0] == 204
    assert caller(port, editor, "DELETE", share)[0] == 204
    assert caller(port, editor, "PUT", share + "?" + query)[0] == 409
    assert caller(port, reader, "GET", team_path)[1]["entries"] == []

    assert caller(port, editor, "PUT", duplicate + "?" + query)[0] == 204
    revised = original | {"text": "构拟团队发运审批记忆已更新", "expectedRevision": 1}
    assert caller(port, editor, "PUT", source, revised)[0] == 200
    assert caller(port, reader, "GET", team_path)[1]["entries"] == []
    latest, query = publish(2)
    assert caller(port, editor, "PUT", latest + "?" + query)[0] == 204
    assert caller(port, reader, "GET", team_path)[1]["entries"][0]["text"] == revised["text"]
    revoke_reader()
    assert caller(port, reader, "GET", team_path)[0] == 403
    assert caller(port, reader, "GET", other_path)[1]["entries"] == []
    assert caller(port, editor, "DELETE", source + "?expectedRevision=2")[0] == 204
    assert caller(port, editor, "GET", team_path)[1]["entries"] == []
    assert caller(port, editor, "PUT", latest + "?" + query)[0] == 409
    print("PASS 团队成员角色、异队与参考空间隔离、精确分享、重试与撤回、源修订与删除传播、成员失权")


def reject_delayed_share(port, editor, reader, workspace, assistant_sql, revoke_editor):
    source = str(uuid4())
    command = {"category": "FACT", "text": "构拟待分享记忆", "expectedRevision": 0}
    assert REQUEST(port, editor, "PUT", PERSONAL + "/" + source, command)[0] == 200
    base = TEAM_PATH + workspace + "/shares"
    target = base + "/" + str(uuid4()) + "?" + urlencode({"memoryId": source, "revision": 1})
    with subprocess.Popen(assistant_sql, stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True) as locker:
        locker.stdin.write(f"START TRANSACTION; SELECT id FROM assistant_personal_memory WHERE id='{source}' FOR UPDATE;\n")
        locker.stdin.flush()
        assert select.select([locker.stdout], [], [], 5)[0] and locker.stdout.readline().strip() == source
        with ThreadPoolExecutor(max_workers=1) as requests:
            sharing = requests.submit(REQUEST, port, editor, "PUT", target)
            try:
                deadline = time.monotonic() + 4
                while time.monotonic() < deadline:
                    queries = subprocess.check_output(assistant_sql, input="SHOW FULL PROCESSLIST;\n", text=True)
                    if source in queries and "FOR SHARE" in queries:
                        break
                    if sharing.done():
                        raise AssertionError(("share reached unexpected result", sharing.result()[0]))
                    time.sleep(0.1)
                else:
                    raise AssertionError("share did not wait on the source row")
                revoke_editor()
            finally:
                locker.stdin.write("COMMIT;\n")
                locker.stdin.close()
            assert sharing.result(timeout=10)[0] == 403
    assert REQUEST(port, reader, "GET", base)[1]["entries"] == []
    print("PASS 实际个人行锁延迟分享时撤销发布者授权，团队未出现该记忆")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--logs", type=Path, required=True)
    parser.add_argument("--mysql-container", required=True)
    args = parser.parse_args()
    prefixes = ("BIZATLAS_V2_AUTHORITY_", "BIZATLAS_V2_ASSISTANT_HISTORY_")
    config = {prefix + suffix: os.environ.get(prefix + suffix, "")
              for prefix in prefixes for suffix in ("JDBC_URL", "DB_USER", "DB_PASSWORD")}
    isolated_db = r"jdbc:mysql://127\.0\.0\.1:[0-9]+/bizatlas_v2_ai_closure_authority"
    authority_url = config[prefixes[0] + "JDBC_URL"]
    assistant_url = config[prefixes[1] + "JDBC_URL"]
    if (not all(config.values()) or not re.fullmatch(isolated_db, authority_url)
            or not re.fullmatch(r"jdbc:mysql://127\.0\.0\.1:[0-9]+/bizatlas_v2_assistant_history_write_team_smoke"
                                r"\?connectionTimeZone=UTC", assistant_url)):
        parser.error("Configure both disposable loopback databases.")
    if args.mysql_container != "bizatlas-v2-ai-capability-closure-db":
        parser.error("Use the dedicated disposable MySQL container.")
    args.logs.mkdir(parents=True, exist_ok=True)

    def mysql_command(prefix):
        schema = config[prefix + "JDBC_URL"].rsplit("/", 1)[1].split("?", 1)[0]
        return ["docker", "--context", "desktop-linux", "exec", "-i",
                "-e", "MYSQL_PWD=" + config[prefix + "DB_PASSWORD"], args.mysql_container,
                "mysql", "--host=127.0.0.1", "--user=" + config[prefix + "DB_USER"],
                "--batch", "--skip-column-names", "--unbuffered", schema]

    def db(sql):
        subprocess.run(mysql_command(prefixes[0]), input=sql, text=True, check=True, stdout=subprocess.DEVNULL)

    with TemporaryDirectory() as directory:
        key = Path(directory) / "issuer.pem"
        issuer, origin = FOUNDATION["start_issuer"](key, [])
        authority_port, assistant_port, gateway_port = [CONVERSATION["loopback_port"]() for _ in range(3)]
        root_env = {name: value for name, value in os.environ.items() if name in ("JAVA_HOME", "PATH", "HOME", "SYSTEMROOT")}
        env = root_env | config | {
            "JAVA_TOOL_OPTIONS": "-Xmx256m -XX:ActiveProcessorCount=2", "BIZATLAS_V2_ISSUER": origin,
            "BIZATLAS_V2_AUTHORITY_PORT": str(authority_port), "BIZATLAS_V2_AUTHORITY_ORIGIN": f"http://127.0.0.1:{authority_port}",
            "BIZATLAS_V2_ASSISTANT_PORT": str(assistant_port), "BIZATLAS_V2_ASSISTANT_HISTORY_ENABLED": "true",
            "BIZATLAS_V2_ASSISTANT_HISTORY_WRITE_ENABLED": "true",
            "BIZATLAS_V2_GATEWAY_PORT": str(gateway_port), "BIZATLAS_V2_REFERENCE_ROUTES_ENABLED": "true",
            "BIZATLAS_V2_ASSISTANT_ROUTE_ENABLED": "true", "BIZATLAS_V2_ASSISTANT_ORIGIN": f"http://127.0.0.1:{assistant_port}",
        }
        editor, reader, outsider, team, other_team = fixture(db, origin)
        sign = FOUNDATION["signed_token"]
        tokens = [sign(key, origin, SCOPE, subject=identity) for identity in (editor, reader, outsider)]

        def revoke(workspace, account, role):
            db(f"""START TRANSACTION;
                SELECT epoch FROM policy_clock WHERE id=1 FOR UPDATE;
                DELETE g FROM workspace_grant g JOIN workspace w ON w.id=g.workspace_id JOIN account a ON a.id=g.account_id
                WHERE w.workspace_key='{workspace}' AND a.login_key='{account}' AND g.role_code='{role}';
                UPDATE policy_clock SET epoch=epoch+1 WHERE id=1;
                COMMIT;""")

        def start_assistant(enabled):
            jar = HERE.parent / "assistant-service/target/assistant-service-2.0.0-SNAPSHOT.jar"
            config = env | {"BIZATLAS_V2_ASSISTANT_TEAM_MEMORY_ENABLED": "true"} if enabled else env
            with (args.logs / f"assistant-team-{enabled}.log").open("wb") as log:
                return subprocess.Popen([FOUNDATION["JAVA"], "-jar", str(jar), "serve"], env=config,
                                        stdout=log, stderr=subprocess.STDOUT)

        authority = assistant = gateway = None
        try:
            authority = FOUNDATION["start_service"]("knowledge-authority", "knowledge-authority", env, args.logs)
            FOUNDATION["wait_ready"](authority, authority_port)
            assistant = start_assistant(False)
            FOUNDATION["wait_ready"](assistant, assistant_port)
            assert REQUEST(assistant_port, tokens[0], "GET", TEAM_PATH + team + "/shares")[0] == 404
            print("PASS 团队记忆默认关闭")
            FOUNDATION["stop"](assistant)
            assistant = start_assistant(True)
            FOUNDATION["wait_ready"](assistant, assistant_port)
            owner_status, _ = REQUEST(authority_port, tokens[0], "GET", "/api/v2/knowledge/reference/assistant-owner")
            assert owner_status == 200, ("Authority owner", owner_status)
            memory_status, _ = REQUEST(assistant_port, tokens[0], "GET", PERSONAL)
            assert memory_status == 200, ("Assistant personal memory", memory_status)
            gateway = FOUNDATION["start_service"]("gateway", "bizatlas-gateway", env, args.logs)
            FOUNDATION["wait_ready"](gateway, gateway_port)
            exercise(gateway_port, REQUEST, *tokens, team, other_team, lambda: revoke(team, reader, "READER"))
            reject_delayed_share(gateway_port, *tokens[:2], other_team, mysql_command(prefixes[1]),
                                 lambda: revoke(other_team, editor, "EDITOR"))
        finally:
            FOUNDATION["stop"](gateway, assistant, authority)
            issuer.shutdown()
            issuer.server_close()


if __name__ == "__main__":
    main()
