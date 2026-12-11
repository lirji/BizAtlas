"""Restore, compare and rehearse data transfer in the isolated Linux acceptance project."""

import argparse
import gzip
import hashlib
import json
import os
from pathlib import Path
import re
import secrets
import stat
import subprocess
import sys
import tempfile
import time
from uuid import UUID


V2 = Path(__file__).resolve().parents[1]
PROJECT = re.compile(r"bizatlas-v2-(?:acceptance(?:-[a-z0-9]+)*|cutover(?:-[a-z0-9]+)+)")
FORMAL_PROJECT = "bizatlas-v2-formal"
RUNTIME_LABEL = "io.bizatlas.v2.runtime"
IDENTIFIER = re.compile(r"[a-z][a-z_0-9]{0,63}")
SHA256 = re.compile(r"[0-9a-f]{64}")
PRIMARY_KEY_MARKER = "PRI"
SOURCE = "bizatlas_v2_r81_source"
CUTOFF = "bizatlas_v2_r81_cutoff"
FIXTURE = "bizatlas_v2_r81_fixture"
ROLLBACK = "bizatlas_v2_r81_rollback"
AUTHORITY = "bizatlas_v2_governance_sandbox_acceptance"
PLANNING = "bizatlas_v2_planning_write_acceptance"
PRODUCTION = "bizatlas_v2_production_write_acceptance"
ASSISTANT = "bizatlas_v2_assistant_history_write_acceptance"
LIVE = (AUTHORITY, PLANNING, PRODUCTION, ASSISTANT, "bizatlas_v2_catalog",
        "bizatlas_v2_reconciliation_acceptance", "bizatlas_v2_keycloak", "bizatlas_v2_xxl_job")
INFRA = frozenset({"mysql", "redis", "elasticsearch", "neo4j", "rocketmq-nameserver", "rocketmq",
                   "nacos", "minio", "otel", "prometheus", "grafana", "loki", "tempo"})
IDENTITY = ("account", "workspace", "workspace_grant", "policy_clock")
REFERENCE = ("taxonomy_version", "collection_version", "knowledge_item", "knowledge_version", "release_manifest",
             "release_card", "release_collection", "release_head")
DRAFT = ("knowledge_draft", "draft_illustration")
PLANNING_WRITES = ("project", "project_snapshot")
PRODUCTION_WRITES = (*DRAFT, "content_task", "import_batch", "import_entry")
ASSISTANT_WRITES = ("assistant_session", "assistant_turn")
R81 = {
    AUTHORITY: (*IDENTITY, *REFERENCE, *DRAFT, "audit_event", "collection_entry", "editor_review", "evidence_link",
                "governance_record", "knowledge_claim", "relation_version", "release_relation", "search_document",
                "source_record", "taxonomy_term", "term_alias", "version_facet"),
    PLANNING: (*IDENTITY, *REFERENCE, *PLANNING_WRITES),
    PRODUCTION: (*IDENTITY, *REFERENCE, *PRODUCTION_WRITES, "audit_event"),
    ASSISTANT: ASSISTANT_WRITES,
}
REVERSE = {PLANNING: PLANNING_WRITES, PRODUCTION: (*PRODUCTION_WRITES, "audit_event"), ASSISTANT: ASSISTANT_WRITES}
SHAPE = set().union(*R81.values(), {"flyway_schema_history"})
CREATE_TABLE = re.compile(rb"^CREATE TABLE `([a-zA-Z0-9_]+)` ")
INSERT_ROW = re.compile(rb"^INSERT INTO `([a-zA-Z0-9_]+)` VALUES ")
REDUNDANT_CHARSET = re.compile(rb"^(  `[^`]+` [^'\n]+? )CHARACTER SET ([a-z0-9]+) (?=COLLATE \2_)")
IMPLICIT_INTEGER_NULL = re.compile(rb"^(  `[^`]+` (?:tinyint|smallint|mediumint|int|bigint)(?: unsigned)?) DEFAULT NULL(?=[,\r\n])")
MAX_SQL_BYTES = 32 * 1024**3
CHANGE_GUARD_SQL = ("CREATE TEMPORARY TABLE change_guard (valid BOOL COMMENT '当前事务对账断言' CHECK(valid=1)) "
                    "ENGINE=InnoDB COMMENT='隔离迁移事务断言'")


def require(condition, message):
    if not condition:
        raise ValueError(message)


def ident(value):
    require(IDENTIFIER.fullmatch(value), f"不支持的数据库标识 {value}")
    return f"`{value}`"


def table_ref(schema, table):
    return f"{ident(schema)}.{ident(table)}"


def run(command, label, *, data=None, stream=None, env=None, output=None, timeout=1800):
    response = subprocess.run(command, input=data, stdin=stream, stdout=output or subprocess.PIPE,
                              stderr=subprocess.PIPE, timeout=timeout, env=env, check=False)
    code = re.search(rb"ERROR (\d+)(?: \([A-Z0-9]+\))?(?: at line (\d+))?", response.stderr)
    sql_error = "" if code is None else "，MySQL " + code[0].decode()
    require(response.returncode == 0, f"{label} 失败（退出码 {response.returncode}{sql_error}）")
    return response.stdout


def docker(*args):
    return run(["docker", *args], "Docker 实例核对", timeout=60).decode()


class Mysql:
    """只通过 Compose 标签定位本机容器，业务写入前要求专用应用已停写。"""

    def __init__(self, project, *, backup_only=False, fenced_v1_source=None):
        formal = project == FORMAL_PROJECT
        require(PROJECT.fullmatch(project) or (formal and (backup_only or fenced_v1_source)),
                "正式项目仅允许备份或绑定停写来源的正向迁移，其他操作限于演练命名空间")
        context = docker("context", "show").strip()
        host = json.loads(docker("context", "inspect", context))[0]["Endpoints"]["docker"]["Host"]
        require(host.startswith("unix://") and os.environ.get("DOCKER_HOST", host).startswith("unix://"),
                "只允许本机 Docker Unix socket")
        ids = self.project_containers(project)
        require(ids, "未找到专用项目容器")
        containers = json.loads(docker("inspect", *ids))
        databases = [item for item in containers if item["Config"]["Labels"].get("com.docker.compose.service") == "mysql"]
        require(len(databases) == 1, "专用项目必须只有一个 MySQL 容器")
        instance = databases[0]
        self.require_fence = formal or project.startswith("bizatlas-v2-cutover-")
        if self.require_fence:
            expected = "formal" if formal else "rehearsal"
            labels = instance["Config"]["Labels"]
            require(labels.get(RUNTIME_LABEL) == expected, "运行环境标签与 Compose 项目不符")
        require(instance["State"]["Status"] == "running" and not instance["HostConfig"]["Privileged"],
                "专用 MySQL 未运行或使用特权模式")
        mounts = [item for item in instance["Mounts"] if item["Destination"] == "/var/lib/mysql"]
        require(len(mounts) == 1 and mounts[0]["Type"] == "volume", "MySQL 数据须使用专用命名卷")
        volume = json.loads(docker("volume", "inspect", mounts[0]["Name"]))[0]
        require((volume.get("Labels") or {}).get("com.docker.compose.project") == project, "MySQL 数据卷归属不符")
        networks = instance["NetworkSettings"]["Networks"]
        require(len(networks) == 1, "MySQL 必须只连接一个专用网络")
        network = json.loads(docker("network", "inspect", next(iter(networks))))[0]
        require((network.get("Labels") or {}).get("com.docker.compose.project") == project, "MySQL 网络归属不符")
        network_members = set((network.get("Containers") or {}).keys())
        require(network_members <= {item["Id"] for item in containers}, "MySQL 网络存在项目外容器")
        require(all(binding["HostIp"] == "127.0.0.1" and binding["HostPort"] != "15173"
                    for bindings in instance["NetworkSettings"]["Ports"].values() for binding in (bindings or ())),
                "MySQL 的所有对外映射须使用隔离回环端口")
        if self.require_fence:
            require(not any(instance["NetworkSettings"]["Ports"].values()), "正式与切换演练 MySQL 不能发布宿主端口")
        self.project = project
        self.container = instance["Id"]
        self.column_catalog = {}
        self.assert_quiet()
        if fenced_v1_source:
            require(self.server_uuid() != fenced_v1_source, "迁移目标不能使用 V1 原 MySQL")

    def server_uuid(self):
        row, = self.sql("SELECT @@server_uuid")
        return str(UUID(row))

    def backup_checkpoint(self):
        # MySQL 写栅栏、应用停写和导出前后的写入位点共同限定多库快照边界。
        self.assert_quiet()
        row = self.sql("SELECT @@server_uuid,@@global.super_read_only,SHA2(@@global.gtid_executed,256),"
                       "(SELECT COUNT(*) FROM information_schema.innodb_trx WHERE trx_rows_modified<>0)")
        require(len(row) == 1, "无法核对 MySQL 停写水位")
        server, fenced, gtid, writers = row[0].split("\t")
        require(SHA256.fullmatch(gtid), "无法核对 MySQL GTID 水位")
        log_position = None
        if self.require_fence:
            require(fenced == "1" and writers == "0", "必须先按窗口规程停写并启用 MySQL super_read_only")
            status = self.sql("SHOW BINARY LOG STATUS")
            require(len(status) == 1, "正式与切换演练数据封存需要本机二进制日志位点")
            binary_log, position, *_ = status[0].split("\t")
            log_position = {"file": binary_log, "position": int(position)}
            quoted = ",".join(f"'{schema}'" for schema in LIVE)
            definitions = self.sql(
                f"SELECT (SELECT COUNT(*) FROM information_schema.triggers WHERE trigger_schema IN ({quoted}))"
                f"+(SELECT COUNT(*) FROM information_schema.routines WHERE routine_schema IN ({quoted}))"
                f"+(SELECT COUNT(*) FROM information_schema.events WHERE event_schema IN ({quoted}))"
                f"+(SELECT COUNT(*) FROM information_schema.views WHERE table_schema IN ({quoted}))"
            )
            require(definitions == ["0"], "发现需要独立导出的视图、触发器、例程或计划事件")
        schemas = set(self.sql("SELECT schema_name FROM information_schema.schemata "
                               "WHERE schema_name NOT IN ('mysql','information_schema','performance_schema','sys')"))
        expected = set(LIVE)
        require(expected <= schemas, "停写实例缺少已登记业务库")
        if self.project == FORMAL_PROJECT:
            # 正向追平使用独立源和截止快照，允许保留其封存库，但拒绝漏存新业务库。
            require(schemas <= expected | {SOURCE, CUTOFF}, "正式 MySQL 出现未登记数据域")
        authority_tail = self.sql(f"SELECT epoch FROM {table_ref(AUTHORITY, 'policy_clock')} WHERE id=1;"
                                  f"SELECT COUNT(*),COUNT(CASE WHEN published_at IS NULL THEN 1 END) "
                                  f"FROM {table_ref(AUTHORITY, 'governance_outbox')}")
        epoch, counts = authority_tail
        outbox, pending = map(int, counts.split("\t"))
        return {"serverUuid": server, "gtidDigest": gtid, "binaryLog": log_position,
                "writeFenceObserved": fenced == "1" and writers == "0",
                "authorityPolicyEpoch": int(epoch), "governanceOutboxRows": outbox, "pendingOutboxRows": pending}

    @staticmethod
    def project_containers(project):
        return docker("ps", "-aq", "--filter", f"label=com.docker.compose.project={project}").splitlines()

    def assert_quiet(self):
        containers = json.loads(docker("inspect", *self.project_containers(self.project)))
        active = {item["Config"]["Labels"].get("com.docker.compose.service") for item in containers
                  if item["State"]["Status"] in {"running", "restarting"}}
        require(active <= INFRA, f"先按验收工具停写，仍活跃的服务 {sorted(active - INFRA, key=str)}")

    def command(self, binary, args, user=None):
        options = ["docker", "exec", "-i"]
        # SQL 脚本与备份以 UTF-8 交换，避免容器默认 latin1 将中文注释或文本写成乱码。
        args = ["--default-character-set=utf8mb4", *args]
        if user:
            return [*options, "-e", "MYSQL_PWD", self.container, binary, "--protocol=socket", "--user=" + user, *args]
        return [*options, self.container, "sh", "-ec", 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec "$@"',
                "rehearsal", binary, "--protocol=socket", "--user=root", *args]

    def sql(self, statement):
        return run(self.command("mysql", ["--batch", "--raw", "--skip-column-names"]), "专用 MySQL SQL",
                   data=statement.encode()).decode().splitlines()

    def empty(self, schema, create=False):
        exists = self.sql(f"SELECT COUNT(*) FROM information_schema.schemata WHERE schema_name='{schema}'")
        require(exists[0] in ("0", "1"), "无法确定库状态")
        if exists[0] == "0":
            require(create, f"预检尚未创建专用库 {schema}")
            self.sql(f"CREATE DATABASE {ident(schema)} CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_as_cs")
        count = self.sql(f"SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='{schema}'")
        require(count == ["0"], f"{schema} 已有表，需使用新项目或保留已有证据")

    def dump(self, schema, table_names, stream, *, extended=False, ddl_only=False):
        args = ["--single-transaction", "--quick", "--skip-comments", "--skip-dump-date", "--skip-add-drop-table",
                "--skip-lock-tables", "--set-gtid-purged=OFF", "--no-tablespaces", "--hex-blob",
                "--skip-triggers", "--extended-insert" if extended else "--skip-extended-insert"]
        if ddl_only:
            args.append("--no-data")
        args.extend((schema, *table_names))
        run(self.command("mysqldump", args), f"导出 {schema}", output=stream)

    def load(self, schema, stream):
        # 导入凭据仅能访问目标库。即使文件含跨库 SQL，也无法修改其他域。
        user = "accept_" + secrets.token_hex(7)
        password = secrets.token_hex(24)
        self.sql(f"CREATE USER '{user}'@'localhost' IDENTIFIED BY '{password}'; "
                 f"GRANT ALL ON {ident(schema)}.* TO '{user}'@'localhost'")
        try:
            run(self.command("mysql", ["--binary-mode", schema], user=user), f"恢复 {schema}", stream=stream,
                env={**os.environ, "MYSQL_PWD": password})
        finally:
            self.sql(f"DROP USER '{user}'@'localhost'")
            self.column_catalog.pop(schema, None)

    def migrations(self, schema, paths):
        for path in paths:
            with path.open("rb") as stream:
                self.load(schema, stream)

    def columns(self, schema, table):
        if schema not in self.column_catalog:
            rows = self.sql("SELECT table_name, column_name, column_key FROM information_schema.columns "
                            f"WHERE table_schema='{schema}' ORDER BY table_name, ordinal_position")
            catalog = {}
            for row in rows:
                name, column, kind = row.split("\t")
                catalog.setdefault(name, {})[column] = kind
            self.column_catalog[schema] = catalog
        columns = self.column_catalog[schema].get(table)
        require(columns, f"{schema}.{table} 缺少物理结构")
        return columns

    def foreign_key_checks(self, schema):
        rows = self.sql("SELECT table_name, constraint_name, column_name, referenced_table_schema, "
                        "referenced_table_name, referenced_column_name FROM information_schema.key_column_usage "
                        f"WHERE table_schema='{schema}' AND referenced_table_name IS NOT NULL "
                        "ORDER BY table_name, constraint_name, ordinal_position")
        constraints = {}
        for row in rows:
            child, constraint, child_col, parent_schema, parent, parent_col = row.split("\t")
            require(parent_schema == schema, "出现未登记的跨域外键")
            constraints.setdefault((child, constraint, parent), []).append((child_col, parent_col))
        checks = []
        for (child, _, parent), pairs in constraints.items():
            present = " AND ".join(f"c.{ident(child_col)} IS NOT NULL" for child_col, _ in pairs)
            related = " AND ".join(f"p.{ident(parent_col)}=c.{ident(child_col)}" for child_col, parent_col in pairs)
            checks.append(f"NOT EXISTS(SELECT 1 FROM {table_ref(schema, child)} c WHERE {present} "
                          f"AND NOT EXISTS(SELECT 1 FROM {table_ref(schema, parent)} p WHERE {related}))")
        return checks


def sha(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def dump_digest(stream, *, normalize_integer_null=False):
    tables = {}
    ddl = None
    for line in stream:
        declaration = CREATE_TABLE.match(line)
        if declaration:
            name = declaration[1].decode()
            require(name not in tables, f"备份重复声明表 {name}")
            ddl = hashlib.sha256()
            tables[name] = ddl, []
        if ddl is not None:
            # 相同显式排序规则已经限定字符集。MySQL 重建列时可能展开原始定义中的冗余字符集。
            normalized = REDUNDANT_CHARSET.sub(rb"\1", line)
            if normalize_integer_null:
                normalized = IMPLICIT_INTEGER_NULL.sub(rb"\1", normalized)
            ddl.update(normalized)
            if line.rstrip().endswith(b";"):
                ddl = None
            continue
        insert = INSERT_ROW.match(line)
        if insert:
            name = insert[1].decode()
            require(name in tables, f"缺少表 {name} 的建表语句")
            tables[name][1].append(hashlib.sha256(line[insert.end():]).digest())
    require(tables and ddl is None, "备份缺少完整表结构")
    return {name: {"ddlSha256": ddl_hash.hexdigest(), "insertStatements": len(rows),
                   "rowMultisetSha256": hashlib.sha256(b"".join(sorted(rows))).hexdigest()}
            for name, (ddl_hash, rows) in sorted(tables.items())}


def copy_snapshot(db, source, tables, destination):
    # 保留冻结 DDL 与外键，大内容直接走同一 InnoDB 实例，避免逐域穿过 Docker 导出并回传。
    with tempfile.TemporaryFile() as ddl:
        db.dump(source, tables, ddl, ddl_only=True)
        ddl.seek(0)
        db.load(destination, ddl)
    copies = [f"INSERT INTO {table_ref(destination, table)} SELECT * FROM {table_ref(source, table)}"
              for table in tables]
    checks = [f"INSERT INTO change_guard VALUES ({check})" for check in db.foreign_key_checks(destination)]
    commands = [f"USE {ident(destination)}", CHANGE_GUARD_SQL, "START TRANSACTION", "SET FOREIGN_KEY_CHECKS=0",
                *copies, "SET FOREIGN_KEY_CHECKS=1", *checks, "COMMIT"]
    db.sql(";\n".join(commands))


def import_archive(db, schema, archive, digest, *, source=False, transactional_rows=False):
    require(archive.is_file() and not archive.is_symlink(), "导入件需要为本机普通文件")
    require(SHA256.fullmatch(digest) and sha(archive) == digest, "备份 SHA-256 与封存摘要不符")
    with gzip.open(archive, "rb") as compressed, tempfile.TemporaryFile() as raw:
        if transactional_rows:
            # 逐行备份保留原始比对粒度。隔离恢复按表提交，避免每行单独请求磁盘持久化。
            raw.write(b"SET SESSION autocommit=0;\n")
        size = 0
        while chunk := compressed.read(2**20):
            size += len(chunk)
            require(size <= MAX_SQL_BYTES, "解压后的备份超过单库 32 GiB 预算")
            raw.write(chunk)
        if transactional_rows:
            raw.write(b"\nCOMMIT;\n")
        raw.seek(0)
        baseline = dump_digest(raw)
        if source:
            require(set(baseline) == SHAPE, "R81 源备份的 35 表与登记的分域映射不一致")
        raw.seek(0)
        db.load(schema, raw)
    if source:
        heads = db.sql(f"SELECT m.sequence_no FROM {table_ref(schema, 'workspace')} w "
                       f"JOIN {table_ref(schema, 'release_head')} h ON h.workspace_id=w.id "
                       f"JOIN {table_ref(schema, 'release_manifest')} m ON m.id=h.manifest_id "
                       "WHERE m.workspace_id=w.id AND m.channel=h.channel "
                       "AND w.workspace_key='reference' AND h.channel='EXPLORE'")
        require(heads == ["81"], "源备份缺少冻结的参考空间 R81 探索发行")
    return baseline


def match(source_alias, target_alias, columns, *, exact=False):
    prefix = "BINARY " if exact else ""
    return " AND ".join(f"{prefix}{source_alias}.{ident(column)} <=> {prefix}{target_alias}.{ident(column)}"
                        for column in columns)


def primary_columns(columns):
    return [column for column, marker in columns.items() if marker == PRIMARY_KEY_MARKER]


def change_set(db, before, after, target, table, direction):
    before_cols = db.columns(before, table)
    after_cols = db.columns(after, table)
    target_cols = db.columns(target, table)
    columns = set(before_cols) & set(after_cols) & set(target_cols)
    cols = [column for column in before_cols if column in columns]
    key = primary_columns(before_cols)
    require(key and set(key) == set(primary_columns(after_cols)) == set(primary_columns(target_cols)),
            f"{table} 的主键映射不一致")
    require(set(before_cols) <= columns, f"{table} 存在未支持的 V1 列映射")
    dst, old, new = [table_ref(schema, table) for schema in (target, before, after)]
    def equivalent(left, right):
        equality = f"{match('l', 'r', key)} AND {match('l', 'r', cols, exact=True)}"
        return (f"NOT EXISTS(SELECT 1 FROM {left} l WHERE NOT EXISTS(SELECT 1 FROM {right} r WHERE {equality}))"
                f" AND NOT EXISTS(SELECT 1 FROM {right} r WHERE NOT EXISTS(SELECT 1 FROM {left} l WHERE {equality}))")
    nonkey = [column for column in cols if column not in key]
    target_key = match("t", "n", key)
    statements = [f"DELETE t FROM {dst} t WHERE NOT EXISTS(SELECT 1 FROM {new} n WHERE {target_key})"]
    if nonkey:
        setters = ",".join(f"t.{ident(column)}=n.{ident(column)}" for column in nonkey)
        statements.append(f"UPDATE {dst} t JOIN {new} n ON {target_key} SET {setters} "
                          f"WHERE NOT ({match('t', 'n', nonkey, exact=True)})")
    names = ",".join(map(ident, cols))
    statements.append(f"INSERT INTO {dst} ({names}) SELECT {names} FROM {new} n "
                      f"WHERE NOT EXISTS(SELECT 1 FROM {dst} t WHERE {target_key})")
    checks = [equivalent(dst, new)]
    if direction == "reverse" and table == "assistant_turn":
        checks.append(f"NOT EXISTS(SELECT 1 FROM {new} WHERE answer_format <> 'V1')")
    return equivalent(dst, old), checks, statements


def apply_changes(db, changes, *, schemas=(), schema=SOURCE):
    prefix = [f"USE {ident(schema)}", CHANGE_GUARD_SQL, "START TRANSACTION"]
    baseline_checks = [f"INSERT INTO change_guard VALUES (({old}) OR ({checks[0]}))" for old, checks, _ in changes]
    invariants = [check for target in schemas for check in db.foreign_key_checks(target)]
    final_checks = [f"INSERT INTO change_guard VALUES ({check})"
                    for check in [*(item for _, checks, _ in changes for item in checks), *invariants]]
    writes = [f"{statement}; SELECT ROW_COUNT()" for _, _, statements in changes for statement in statements]
    result = db.sql(";\n".join([*prefix, *baseline_checks, "SET FOREIGN_KEY_CHECKS=0", *writes,
                                "SET FOREIGN_KEY_CHECKS=1", *final_checks, "COMMIT"]))
    return {"affectedRows": sum(map(int, result)), "verifiedTables": len(changes)}


def migrate_r81(db, args):
    db.empty(SOURCE, create=True)
    for schema in R81:
        db.empty(schema)
    import_archive(db, SOURCE, args.dump, args.sha256, source=True)
    authority_sql = V2 / "knowledge-authority/migrations"
    for schema, tables in R81.items():
        if schema == ASSISTANT:
            db.migrations(ASSISTANT, sorted((V2 / "assistant-service/migrations").glob("V*.sql")))
            for table in ASSISTANT_WRITES:
                cols = ",".join(map(ident, db.columns(SOURCE, table)))
                db.sql(f"INSERT INTO {table_ref(ASSISTANT, table)} ({cols}) SELECT {cols} FROM {table_ref(SOURCE, table)}")
            continue
        copy_snapshot(db, SOURCE, tables, schema)
        if schema == AUTHORITY:
            db.migrations(schema, sorted(authority_sql.glob("V*.sql")))
        else:
            db.migrations(schema, [authority_sql / "V001__external_identity.sql"])
        if schema == PRODUCTION:
            # R81 已有导入和任务表，只增加两项生产工作稿兼容迁移。
            db.migrations(schema, sorted((V2 / "production-service/migrations").glob("V00[12]__*.sql")))
    changes = [change_set(db, SOURCE, SOURCE, schema, table, "forward")
               for schema, tables in R81.items() for table in tables]
    checks = [items[0] for _, items, _ in changes]
    checks.extend(check for schema in R81 for check in db.foreign_key_checks(schema))
    require(db.sql(";\n".join(f"SELECT {check}" for check in checks)) == ["1"] * len(checks),
            "分域初始快照逐表对账或外键校验失败")
    return {"sourceSha256": args.sha256, "scope": "R81 分域初始快照",
            "domainTables": {schema: len(names) for schema, names in R81.items()}, "verifiedTables": len(changes)}



def make_cutoff_fixture(db, args):
    """在 R81 冻结副本中构造新增、更新和删除，并将完整截止点打包。"""
    require(not args.archive.exists(), "构拟截止文件已存在，不能覆盖")
    db.empty(FIXTURE, create=True)
    copy_snapshot(db, SOURCE, sorted(SHAPE), FIXTURE)
    project = table_ref(FIXTURE, "project")
    task = table_ref(FIXTURE, "content_task")
    session = table_ref(FIXTURE, "assistant_session")
    targets = db.sql(f"SELECT MIN(id) FROM {task}; SELECT MIN(id) FROM {session}; SELECT MIN(id) FROM {project}")
    require(len(targets) == 3 and "NULL" not in targets, "冻结快照缺少构拟增量所需的既有记录")
    counts = db.sql(f"START TRANSACTION; INSERT INTO {project} "
                    "(workspace_id,owner_id,project_key,title,release_sequence,created_at) "
                    "SELECT workspace_id,owner_id,'linux-acceptance-fixture','隔离验收构拟项目',release_sequence,UTC_TIMESTAMP(6) "
                    f"FROM {table_ref(SOURCE, 'project')} ORDER BY id LIMIT 1; SELECT ROW_COUNT(); "
                    f"UPDATE {session} SET label='隔离验收构拟会话' ORDER BY id LIMIT 1; SELECT ROW_COUNT(); "
                    f"DELETE FROM {task} ORDER BY id LIMIT 1; SELECT ROW_COUNT(); COMMIT")
    require(counts == ["1", "1", "1"], "构拟快照的新增、更新或删除未各提交一条")
    with tempfile.TemporaryFile() as raw:
        db.dump(FIXTURE, (), raw, extended=True)
        raw.seek(0)
        with args.archive.open("xb") as output, gzip.GzipFile(fileobj=output, mode="wb", mtime=0) as archive:
            while chunk := raw.read(2**20):
                archive.write(chunk)
    return {"scope": "构拟 R81 截止快照", "cutoffSha256": sha(args.archive),
            "changes": {"planningInsert": 1, "assistantUpdate": 1, "productionDelete": 1}}

def catch_up(db, args):
    require(SHA256.fullmatch(args.sha256), "截止快照需要摘要")
    seal = table_ref(CUTOFF, "acceptance_snapshot")
    sealed = db.sql("SELECT COUNT(*) FROM information_schema.tables "
                    f"WHERE table_schema='{CUTOFF}' AND table_name='acceptance_snapshot'")
    if sealed == ["0"]:
        db.empty(CUTOFF, create=True)
        import_archive(db, CUTOFF, args.dump, args.sha256, source=True)
        db.sql(f"CREATE TABLE {seal} (digest CHAR(64) CHARACTER SET ascii PRIMARY KEY "
               "COMMENT '封存的截止快照 SHA-256') ENGINE=InnoDB COMMENT='隔离增量截止点' ; "
               f"INSERT INTO {seal} VALUES ('{args.sha256}')")
    else:
        require(db.sql(f"SELECT digest FROM {seal}") == [args.sha256], "已登记另一截止快照，禁止覆盖")
    for schema in (AUTHORITY, PLANNING, PRODUCTION):
        require(db.sql(f"SELECT COUNT(*) FROM {table_ref(schema, 'external_identity_binding')}") == ["0"],
                "V1 截止快照必须在加载 V2 身份绑定前追平")
    require(db.sql(f"SELECT COUNT(*) FROM {table_ref(AUTHORITY, 'governance_outbox')}") == ["0"], "已有 V2 发行写入")
    require(db.sql(f"SELECT COUNT(*) FROM {table_ref(ASSISTANT, 'assistant_turn_request')}") == ["0"], "已有 V2 助手运行回执")
    require(db.sql(f"SELECT COUNT(*) FROM {table_ref(PRODUCTION, 'draft_illustration')} WHERE superseded_by IS NOT NULL")
            == ["0"], "V2 已有素材替换，无法安全套用 V1 截止快照")
    require(db.sql(f"SELECT COUNT(*) FROM {table_ref(PRODUCTION, 'knowledge_draft')} WHERE authority_base_id IS NOT NULL")
            == ["0"], "V2 已有工作稿使用新治理基准")
    changes = [change_set(db, SOURCE, CUTOFF, schema, table, "forward")
               for schema, tables in R81.items() for table in tables]
    return {"scope": "V1 截止快照至 V2 分域增量", "cutoffSha256": args.sha256, **apply_changes(db, changes, schemas=R81)}


def verify_final(db, args):
    """重开窗口时，只读复验同一截止内容和已迁目标，保留原身份绑定。"""
    require(db.project == FORMAL_PROJECT, "正式快照复验限正式迁移目标")
    seal = table_ref(CUTOFF, "acceptance_snapshot")
    require(db.sql(f"SELECT digest FROM {seal}") == [args.sha256], "V1 截止数据已改变，不能复用原追平结果")
    identity = ("('service-account-bizatlas-v2-search-projection','service-account-bizatlas-v2-graph-projection',"
                "'service-account-bizatlas-v2-reference-rebuild')")
    tech_accounts = f"SELECT id FROM {table_ref(AUTHORITY, 'account')} WHERE login_key IN {identity}"
    checks = []
    for schema, tables in R81.items():
        for table in tables:
            columns = db.columns(CUTOFF, table)
            target_columns = db.columns(schema, table)
            key = primary_columns(columns)
            require(key and set(key) == set(primary_columns(target_columns)) and columns.keys() <= target_columns.keys(),
                    f"{table} 的正式目标与截止点列映射不一致")
            cutoff, target = table_ref(CUTOFF, table), table_ref(schema, table)
            # 只接受开通流程为三具名运维主体登记的参考库全域读者，原业务行仍需双向逐字段相等。
            if (schema, table) == (AUTHORITY, "account"):
                target = f"(SELECT * FROM {target} WHERE id NOT IN ({tech_accounts}))"
            if (schema, table) == (AUTHORITY, "workspace_grant"):
                target = (f"(SELECT * FROM {target} WHERE NOT (account_id IN ({tech_accounts}) AND role_code='READER' "
                          f"AND domain_code='*' AND workspace_id IN (SELECT id FROM {table_ref(AUTHORITY, 'workspace')} "
                          "WHERE workspace_key='reference')))")
            equality = f"{match('s', 't', key)} AND {match('s', 't', columns, exact=True)}"
            checks.append(f"NOT EXISTS(SELECT 1 FROM {cutoff} s WHERE NOT EXISTS(SELECT 1 FROM {target} t WHERE {equality}))"
                          f" AND NOT EXISTS(SELECT 1 FROM {target} t WHERE NOT EXISTS(SELECT 1 FROM {cutoff} s WHERE {equality}))")
    foreign_keys = [check for schema in R81 for check in db.foreign_key_checks(schema)]
    all_checks = checks + foreign_keys
    require(db.sql(";\n".join(f"SELECT {check}" for check in all_checks)) == ["1"] * len(all_checks),
            "已迁目标的正式业务行或外键与最新停止写入的源不符")
    return {"scope": "同一 V1 截止点的四域只读复验", "cutoffSha256": args.sha256,
            "verifiedTables": len(checks), "affectedRows": 0}



def make_rollback_fixture(db, _args):
    """以三个域的 V1 兼容变更确认回退真正保全了已提交写入。"""
    require(db.sql(f"SELECT COUNT(*) FROM {table_ref(CUTOFF, 'acceptance_snapshot')}") == ["1"],
            "需先追平已封存的截止数据")
    for schema in (AUTHORITY, PLANNING, PRODUCTION):
        require(db.sql(f"SELECT COUNT(*) FROM {table_ref(schema, 'external_identity_binding')}") == ["0"],
                "构拟回退写入应先于工程身份绑定")
    project = table_ref(PLANNING, "project")
    task = table_ref(PRODUCTION, "content_task")
    sessions = table_ref(ASSISTANT, "assistant_session")
    targets = db.sql(f"SELECT MIN(id) FROM {project}; SELECT MIN(id) FROM {task}; SELECT MIN(id) FROM {sessions}")
    require(len(targets) == 3 and "NULL" not in targets, "缺少三域构拟写入所需的既有记录")
    counts = db.sql(f"USE {ident(CUTOFF)}; {CHANGE_GUARD_SQL}; START TRANSACTION; "
                    f"UPDATE {project} SET lock_version=lock_version+(title<>'隔离回退保全项目'), "
                    "title='隔离回退保全项目' ORDER BY id LIMIT 1; SET @planning=ROW_COUNT(); "
                    f"UPDATE {task} SET lock_version=lock_version+(title<>'隔离回退保全任务'), "
                    "title='隔离回退保全任务' ORDER BY id LIMIT 1; SET @production=ROW_COUNT(); "
                    f"UPDATE {sessions} SET updated_at=IF(label='隔离回退保全会话',updated_at,UTC_TIMESTAMP(6)), "
                    "label='隔离回退保全会话' ORDER BY id LIMIT 1; SET @assistant=ROW_COUNT(); "
                    "INSERT INTO change_guard VALUES (@planning=@production AND @production=@assistant); "
                    "SELECT @planning; SELECT @production; SELECT @assistant; COMMIT")
    return {"scope": "隔离 V2 构拟提交", "writes": dict(zip(("planning", "production", "assistant"),
                                                                     map(int, counts), strict=True))}

def reverse(db, _args):
    for table in ("governance_outbox", "governance_replay", "governance_outbox_recovery"):
        require(db.sql(f"SELECT COUNT(*) FROM {table_ref(AUTHORITY, table)}") == ["0"], "V2 已有需另行补偿的治理写入")
    require(db.sql(f"SELECT COUNT(*) FROM {table_ref(PRODUCTION, 'knowledge_draft')} WHERE authority_base_id IS NOT NULL")
            == ["0"], "V2 工作稿依赖 V1 无法表示的精确基准")
    require(db.sql(f"SELECT COUNT(*) FROM {table_ref(PRODUCTION, 'draft_illustration')} WHERE superseded_by IS NOT NULL")
            == ["0"], "V2 已有需另行补偿的素材替换")
    require(db.sql(f"SELECT COUNT(*) FROM {table_ref(ASSISTANT, 'assistant_turn')} WHERE answer_format <> 'V1'")
            == ["0"], "V2 私有回合格式需要独立补偿，已保留原库")
    checks = [(owner, table, change_set(db, CUTOFF, CUTOFF, owner, table, "forward")[0])
              for owner, all_tables in R81.items() for table in sorted(set(all_tables) - set(REVERSE.get(owner, ())))]
    outcomes = db.sql(";\n".join(f"SELECT {check}" for _, _, check in checks))
    for (owner, table, _), verified in zip(checks, outcomes, strict=True):
        require(verified == "1", f"{owner}.{table} 有未映射业务写入，需另行补偿")
    db.empty(ROLLBACK, create=True)
    copy_snapshot(db, CUTOFF, sorted(SHAPE), ROLLBACK)
    changes = [change_set(db, CUTOFF, schema, ROLLBACK, table, "reverse")
               for schema, tables in REVERSE.items() for table in tables]
    return {"scope": "隔离回退库中的 V1 可表示业务写入", "rollbackSchema": ROLLBACK,
            **apply_changes(db, changes, schema=CUTOFF, schemas=(ROLLBACK,)), "formalWriteHandoff": False}


def backup(db, args):
    checkpoint = db.backup_checkpoint()
    args.bundle.mkdir(mode=0o700)
    manifest = {}
    for schema in LIVE:
        with tempfile.TemporaryFile() as raw:
            db.dump(schema, (), raw)
            raw.seek(0)
            tables = dump_digest(raw)
            raw.seek(0)
            target = args.bundle / f"{schema}.sql.gz"
            with gzip.open(target, "wb") as archive:
                while chunk := raw.read(2**20):
                    archive.write(chunk)
        manifest[schema] = {"sha256": sha(target), "tables": tables}
    require(db.backup_checkpoint() == checkpoint, "导出期间 MySQL 写入水位发生变化")
    path = args.bundle / "manifest.json"
    path.write_text(json.dumps(manifest, sort_keys=True, indent=2) + "\n", encoding="utf-8")
    return {"scope": "已停写的八个 V2 数据库", "schemas": list(LIVE), "manifestSha256": sha(path),
            "checkpoint": checkpoint}


def verified_file(path, expected_digest):
    require(path.is_file() and not path.is_symlink() and SHA256.fullmatch(expected_digest)
            and sha(path) == expected_digest, f"备份文件摘要不符 {path.name}")


def backup_manifest(bundle, digest):
    path = bundle / "manifest.json"
    verified_file(path, digest)
    manifest = json.loads(path.read_text(encoding="utf-8"))
    require(set(manifest) == set(LIVE), "恢复清单没有完整覆盖八个 V2 数据库")
    for schema, expected in manifest.items():
        verified_file(bundle / f"{schema}.sql.gz", expected["sha256"])
    return manifest


def verify_restored_schema(db, schema, archive, expected):
    with tempfile.TemporaryFile() as raw:
        db.dump(schema, (), raw)
        raw.seek(0)
        if dump_digest(raw) != expected:
            # 原始摘要无变化时，才允许 MySQL 将 Keycloak 隐式空默认值写成等价显式定义。
            raw.seek(0)
            with gzip.open(archive, "rb") as backup:
                require(dump_digest(backup) == expected, f"备份逐表摘要与封存清单不符 {schema}")
                backup.seek(0)
                require(dump_digest(raw, normalize_integer_null=True) ==
                        dump_digest(backup, normalize_integer_null=True), f"恢复后逐表摘要不符 {schema}")


def restore(db, args):
    manifest = backup_manifest(args.bundle, args.manifest_sha256)
    for schema in LIVE:
        db.empty(schema)
    for schema, expected in manifest.items():
        archive = args.bundle / f"{schema}.sql.gz"
        imported = import_archive(db, schema, archive, expected["sha256"], transactional_rows=True)
        require(imported == expected["tables"], f"备份逐表摘要与封存清单不符 {schema}")
        verify_restored_schema(db, schema, archive, imported)
    return {"scope": "静止状态下的八个 V2 数据库逐表恢复", "schemas": list(LIVE),
            "databaseRpoRows": 0, "manifestSha256": args.manifest_sha256}


def verified_v1_source(args):
    require(args.source_receipt and args.source_receipt_sha256, "正式正向迁移需要 V1 最终停写快照回执及摘要")
    verified_file(args.source_receipt, args.source_receipt_sha256)
    source = json.loads(args.source_receipt.read_text(encoding="utf-8"))
    state = source["source"]
    require(state["readOnly"] == state["superReadOnly"] == "1" and state["persisted"] == ["ON"],
            "V1 最终快照没有持久化停写证明")
    verified_file(args.source_receipt.parent / "capture.json", source["captureSha256"])
    daily = source["dailyDatabase"]
    expected = args.source_receipt.parent / daily["file"]
    require(daily["file"] == expected.name and expected.resolve() == args.dump.resolve()
            and args.sha256 == daily["sha256"] and args.dump.stat().st_size == daily["bytes"],
            "正向迁移输入与 V1 最终快照不符")
    verified_file(args.dump, args.sha256)
    return str(UUID(state["uuid"]))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--project", required=True)
    parser.add_argument("--output", required=True, type=Path)
    actions = parser.add_subparsers(dest="action", required=True)
    for action, handler in (("init-r81", migrate_r81), ("catch-up", catch_up), ("verify-final", verify_final)):
        command = actions.add_parser(action)
        command.add_argument("--dump", required=True, type=Path)
        command.add_argument("--sha256", required=True)
        command.add_argument("--source-receipt", type=Path)
        command.add_argument("--source-receipt-sha256")
        command.set_defaults(handler=handler)
    command = actions.add_parser("make-cutoff-fixture")
    command.add_argument("--archive", required=True, type=Path)
    command.set_defaults(handler=make_cutoff_fixture)
    actions.add_parser("make-rollback-fixture").set_defaults(handler=make_rollback_fixture)
    actions.add_parser("reverse").set_defaults(handler=reverse)
    command = actions.add_parser("backup")
    command.add_argument("--bundle", required=True, type=Path)
    command.set_defaults(handler=backup)
    command = actions.add_parser("restore")
    command.add_argument("--bundle", required=True, type=Path)
    command.add_argument("--manifest-sha256", required=True)
    command.set_defaults(handler=restore)
    args = parser.parse_args()
    os.umask(0o077)
    start = time.monotonic()
    try:
        descriptor = os.open(args.output, os.O_WRONLY | os.O_CREAT | os.O_EXCL, stat.S_IRUSR | stat.S_IWUSR)
    except OSError as error:
        print(f"无法创建受限回执 · {error}", file=sys.stderr)
        return 1
    with os.fdopen(descriptor, "w") as output:
        receipt = {"project": args.project, "action": args.action}
        try:
            forward = args.action in {"init-r81", "catch-up", "verify-final"}
            source_uuid = verified_v1_source(args) if forward and args.project == FORMAL_PROJECT else None
            db = Mysql(args.project, backup_only=args.action == "backup", fenced_v1_source=source_uuid)
            target_uuid = db.server_uuid() if forward else None
            receipt.update(args.handler(db, args))
            db.assert_quiet()
            if forward:
                require(db.server_uuid() == target_uuid, "正向迁移期间目标 MySQL 已变化")
                receipt["targetDatabaseUuid"] = target_uuid
            if source_uuid:
                receipt.update(v1SnapshotSha256=args.source_receipt_sha256, sourceDatabaseUuid=source_uuid)
            receipt["status"] = "pass"
        except (OSError, ValueError, subprocess.TimeoutExpired, KeyError) as error:
            receipt.update(status="failed", error=str(error))
            print(f"数据预演受阻 · {error}", file=sys.stderr)
        receipt["elapsedSeconds"] = round(time.monotonic() - start, 3)
        json.dump(receipt, output, ensure_ascii=False, indent=2)
        output.write("\n")
    return int(receipt["status"] != "pass")


if __name__ == "__main__":
    sys.exit(main())
