"""封存停写后的 V2 数据，验证归档并在隔离 MySQL 准备 V1 恢复候选。"""

import argparse
import gzip
import json
import os
from pathlib import Path
import runpy
import shutil
import subprocess
import tempfile
from types import SimpleNamespace
from uuid import UUID


DATA = SimpleNamespace(**runpy.run_path(Path(__file__).with_name("rehearse-linux-data.py")))
require, ident, ref = DATA.require, DATA.ident, DATA.table_ref
AUTHORITY, PLANNING, PRODUCTION, ASSISTANT = DATA.AUTHORITY, DATA.PLANNING, DATA.PRODUCTION, DATA.ASSISTANT
CUTOFF, ROLLBACK = DATA.CUTOFF, DATA.ROLLBACK
BUNDLE_VERSION = "bizatlas-v2-write-recovery/v1"
MAX_MEDIA_BYTES = 8 * 1024 * 1024
AUTHORITY_ONLY = set(DATA.R81[AUTHORITY]) - {*DATA.DRAFT, "audit_event"}
DIRECT = {AUTHORITY: AUTHORITY_ONLY, PLANNING: DATA.PLANNING_WRITES,
          PRODUCTION: set(DATA.PRODUCTION_WRITES) - set(DATA.DRAFT), ASSISTANT: ("assistant_session",),
          CUTOFF: ("flyway_schema_history",)}


def private_json(path, content):
    with path.open("x", encoding="utf-8") as output:
        json.dump(content, output, ensure_ascii=False, indent=2, sort_keys=True)
        output.write("\n")


def read_json(path):
    require(path.is_file() and not path.is_symlink(), f"报告必须为普通文件 {path.name}")
    with path.open("rb") as stream:
        payload = stream.read(8 * 1024 * 1024 + 1)
    require(len(payload) <= 8 * 1024 * 1024, f"报告超出读取预算 {path.name}")
    return json.loads(payload)


def copy_checked(source, target, digest):
    DATA.verified_file(source, digest)
    with source.open("rb") as original, target.open("xb") as output:
        shutil.copyfileobj(original, output, 2**20)
    DATA.verified_file(target, digest)


def media_inventory(root, expected_manifest):
    require(root.is_dir() and not root.is_symlink(), "媒体必须来自独立的备份目录")
    manifest = root / "manifest.json"
    DATA.verified_file(manifest, expected_manifest)
    assets = read_json(manifest)["assets"]
    require(isinstance(assets, list) and 0 < len(assets) <= 1000, "媒体清单数量无效")
    keys = [(asset["sequence"], asset["knowledgeId"], asset["version"], asset["assetId"]) for asset in assets]
    require(len(keys) == len(set(keys)), "媒体清单含有重复的精确引用")
    digests = {asset["sha256"] for asset in assets}
    require(all(DATA.SHA256.fullmatch(value) for value in digests), "媒体清单含无效摘要")
    objects = root / "objects"
    require(objects.is_dir() and not objects.is_symlink(), "缺少对象文件目录")
    expected_files = {digest + ".png" for digest in digests}
    require({path.name for path in objects.iterdir()} == expected_files, "媒体对象文件与清单不一致")
    total = 0
    for digest in sorted(digests):
        path = objects / f"{digest}.png"
        DATA.verified_file(path, digest)
        size = path.stat().st_size
        require(0 < size <= MAX_MEDIA_BYTES, "媒体对象超出单件大小限制")
        total += size
    return {"manifestSha256": expected_manifest, "references": len(keys), "objects": len(digests), "bytes": total}


def validate_governance(path, checkpoint, source_project):
    recovery = read_json(path)
    require(recovery["project"] == source_project and recovery.get("serverId") == checkpoint["serverUuid"]
            and recovery.get("policyEpoch") == checkpoint["authorityPolicyEpoch"]
            and recovery.get("writeFenceObserved") is True and recovery.get("state") == "passed",
            "治理共同水位与封存的数据库来源或策略修订不一致")
    events = recovery["events"]
    event_ids = {UUID(item["eventId"]) for item in events}
    require(len(event_ids) == len(events) and len(events) <= checkpoint["governanceOutboxRows"],
            "治理回执与已保全的出箱数不一致")
    return {"sha256": DATA.sha(path), "events": len(events)}


def validate_bundle(bundle, contents):
    require(bundle.is_dir() and not bundle.is_symlink(), "恢复包必须位于真实独立目录")
    require(contents["schemaVersion"] == BUNDLE_VERSION, "不支持的恢复包版本")
    source = bundle / "database-source.json"
    DATA.verified_file(source, contents["databaseSourceSha256"])
    database = read_json(source)
    project = database["project"]
    checkpoint = database["checkpoint"]
    require(database["action"] == "backup" and database["status"] == "pass"
            and checkpoint["writeFenceObserved"] is True and set(database["schemas"]) == set(DATA.LIVE)
            and (project == DATA.FORMAL_PROJECT or DATA.PROJECT.fullmatch(project)), "数据库备份缺少正式停写证据")
    UUID(checkpoint["serverUuid"])
    marker = checkpoint["binaryLog"]
    require(bool(marker["file"]) and type(marker["position"]) is int and marker["position"] >= 4
            and DATA.SHA256.fullmatch(checkpoint["gtidDigest"]), "停写备份缺少完整写入位点")
    require(0 <= checkpoint["pendingOutboxRows"] <= checkpoint["governanceOutboxRows"], "数据库出箱计数无效")
    storage = bundle / "database"
    require(storage.is_dir() and not storage.is_symlink(), "数据分片目录不可用")
    dump_manifest = DATA.backup_manifest(storage, database["manifestSha256"])
    candidate_file = bundle / "candidate.json"
    DATA.verified_file(candidate_file, contents["candidateSha256"])
    candidate = read_json(candidate_file)
    media_digest = candidate["configurationAndSnapshotSha256"]["assets/media/manifest.json"]
    resources = media_inventory(bundle / "media", media_digest)
    DATA.verified_file(bundle / "v1-cutoff.sql.gz", contents["v1CutoffSha256"])
    governance = contents.get("governance")
    if governance is not None:
        require(validate_governance(bundle / "governance.json", checkpoint, project) == governance, "治理回执已变化")
    return database, dump_manifest, resources


def seal(args):
    database = read_json(args.database_receipt)
    manifest_sha = database["manifestSha256"]
    dumps = DATA.backup_manifest(args.database, manifest_sha)
    DATA.verified_file(args.candidate, args.candidate_sha256)
    candidate = read_json(args.candidate)
    media_digest = candidate["configurationAndSnapshotSha256"]["assets/media/manifest.json"]
    media_inventory(args.media, media_digest)
    target = args.bundle
    target.mkdir(mode=0o700)
    (target / "database").mkdir(mode=0o700)
    (target / "media" / "objects").mkdir(parents=True, mode=0o700)
    copy_checked(args.database_receipt, target / "database-source.json", DATA.sha(args.database_receipt))
    copy_checked(args.database / "manifest.json", target / "database" / "manifest.json", manifest_sha)
    for schema, receipt in dumps.items():
        name = f"{schema}.sql.gz"
        copy_checked(args.database / name, target / "database" / name, receipt["sha256"])
    copy_checked(args.candidate, target / "candidate.json", args.candidate_sha256)
    copy_checked(args.cutoff, target / "v1-cutoff.sql.gz", args.cutoff_sha256)
    copy_checked(args.media / "manifest.json", target / "media" / "manifest.json", media_digest)
    for item in (args.media / "objects").iterdir():
        copy_checked(item, target / "media" / "objects" / item.name, item.stem)
    contents = {"schemaVersion": BUNDLE_VERSION, "databaseSourceSha256": DATA.sha(target / "database-source.json"),
                "candidateSha256": args.candidate_sha256, "v1CutoffSha256": args.cutoff_sha256}
    if args.governance:
        governance = validate_governance(args.governance, database["checkpoint"], database["project"])
        copy_checked(args.governance, target / "governance.json", governance["sha256"])
        contents["governance"] = governance
    database, dumps, resources = validate_bundle(target, contents)
    private_json(target / "seal.json", contents)
    return bundle_result(target, database, dumps, resources)


def bundle_result(bundle, database, dumps, resources):
    return {"bundleSha256": DATA.sha(bundle / "seal.json"), "sourceProject": database["project"],
            "databaseSchemas": len(dumps), "databaseTables": sum(len(value["tables"]) for value in dumps.values()),
            "checkpoint": database["checkpoint"], "registeredMedia": resources,
            "formalWriteHandoff": False}


def verify(args):
    path = args.bundle / "seal.json"
    DATA.verified_file(path, args.bundle_sha256)
    contents = read_json(path)
    database, dumps, resources = validate_bundle(args.bundle, contents)
    return contents, database, dumps, resources


def source_columns(columns, alias, replacements=None):
    replacements = replacements or {}
    return ",".join(f"{replacements[column]} AS {ident(column)}" if column in replacements else
                    f"{alias}.{ident(column)}" for column in columns)


def raw_select(schema, table, columns, *, alias="s", where=None, replacements=None):
    return (f"SELECT {source_columns(columns, alias, replacements)} FROM {ref(schema, table)} {alias}"
            + (f" WHERE {where}" if where else ""))


def authority_base_join(draft):
    # 使用精确发行成员找到 V1 的本地递增版本键。只按 stable_id 匹配会将历史稿关联到其他发行。
    return (f"LEFT JOIN {ref(AUTHORITY, 'release_manifest')} m ON m.workspace_id={draft}.workspace_id "
            f"AND m.channel='EXPLORE' AND m.sequence_no={draft}.authority_base_release "
            f"LEFT JOIN {ref(AUTHORITY, 'knowledge_item')} k ON k.workspace_id={draft}.workspace_id "
            f"AND k.stable_id={draft}.authority_base_id "
            f"LEFT JOIN {ref(AUTHORITY, 'knowledge_version')} v ON v.item_id=k.id AND v.version_no={draft}.authority_base_version "
            f"LEFT JOIN {ref(AUTHORITY, 'release_card')} c ON c.manifest_id=m.id AND c.item_id=k.id AND c.version_id=v.id")


def draft_source(table, columns, keys):
    key_match = DATA.match("a", "p", keys)
    missing_production = f"NOT EXISTS(SELECT 1 FROM {ref(PRODUCTION, table)} p WHERE {key_match})"
    right = raw_select(AUTHORITY, table, columns, alias="a", where=missing_production)
    if table == "draft_illustration":
        return raw_select(PRODUCTION, table, columns, alias="p") + " UNION ALL " + right
    exact_base = {"base_version_id": "COALESCE(p.base_version_id,c.version_id)",
                  "base_release": "COALESCE(p.base_release,p.authority_base_release)"}
    left = (f"SELECT {source_columns(columns, 'p', exact_base)} "
            f"FROM {ref(PRODUCTION, table)} p {authority_base_join('p')}")
    return left + " UNION ALL " + right


def production_audit_delta():
    return (f"NOT EXISTS(SELECT 1 FROM {ref(CUTOFF, 'audit_event')} f WHERE f.id=p.id)")


def audit_source(columns):
    # Authority 保留原 ID，Production 新行使用一致的顺序递增，原 ID 仍在封存的独立库中可追溯。
    maximum = f"(SELECT COALESCE(MAX(a.id),0) FROM {ref(AUTHORITY, 'audit_event')} a)"
    production = raw_select(PRODUCTION, "audit_event", columns, alias="p", where=production_audit_delta(),
                            replacements={"id": f"{maximum} + ROW_NUMBER() OVER(ORDER BY p.id)"})
    return raw_select(AUTHORITY, "audit_event", columns) + " UNION ALL " + production


RESTRICTED_ANSWER = ("JSON_OBJECT('status','NO_MATCH','release',JSON_OBJECT('workspace','reference',"
                     "'channel','EXPLORE','sequence',s.answer->'$.sequence','selection','PINNED'),"
                     "'knowledge',JSON_ARRAY(),'findings',JSON_ARRAY(),'snapshot',-1,'modules',JSON_ARRAY())")


def assistant_source(columns):
    # V1 仍能读问题和时间。旧历史读路径会因策略修订不同隐藏无证据的替代表达，原回答只在 V2 恢复。
    return raw_select(ASSISTANT, "assistant_turn", columns,
                      replacements={"answer": f"CAST(CASE s.answer_format WHEN 'V1' THEN s.answer "
                                              f"ELSE {RESTRICTED_ANSWER} END AS JSON)"})


def mapped_selects(db):
    result = {}
    for owner, tables in DIRECT.items():
        for table in tables:
            columns = db.columns(CUTOFF, table)
            require(set(columns) <= set(db.columns(owner, table)), f"未登记 V1 列 {table}")
            result[table] = raw_select(owner, table, columns)
    for table in DATA.DRAFT:
        columns = db.columns(CUTOFF, table)
        keys = DATA.primary_columns(columns)
        result[table] = draft_source(table, columns, keys)
    result["audit_event"] = audit_source(db.columns(CUTOFF, "audit_event"))
    result["assistant_turn"] = assistant_source(db.columns(CUTOFF, "assistant_turn"))
    require(set(result) == DATA.SHAPE, "反向映射与 V1 权威表集不一致")
    return result


def exact_backup_checks(db):
    # 已签收的审计只追加，原审核附件按精确主键保全。发现冲突就拒绝覆盖任一副本。
    audit_columns = db.columns(CUTOFF, "audit_event")
    for schema in (AUTHORITY, PRODUCTION):
        same = DATA.match("f", "s", audit_columns, exact=True)
        yield (f"{schema} 原审计",
               f"NOT EXISTS(SELECT 1 FROM {ref(CUTOFF, 'audit_event')} f WHERE NOT EXISTS("
               f"SELECT 1 FROM {ref(schema, 'audit_event')} s WHERE s.id=f.id AND {same}))")
    table = "draft_illustration"
    columns = db.columns(CUTOFF, table)
    keys = DATA.primary_columns(columns)
    # Authority 写的是送审时的图片副本。V1.created_at 表示首次上传，沿用 Production 的原时间。
    image_content = [column for column in columns if column != "created_at"]
    yield ("审核历史图像",
           f"NOT EXISTS(SELECT 1 FROM {ref(AUTHORITY, table)} a INNER JOIN {ref(PRODUCTION, table)} p "
           f"ON {DATA.match('a', 'p', keys)} WHERE NOT ({DATA.match('a', 'p', image_content, exact=True)}))")
    table = "knowledge_draft"
    columns = db.columns(CUTOFF, table)
    keys = DATA.primary_columns(columns)
    yield ("审核冻结稿与当前工作稿",
           f"NOT EXISTS(SELECT 1 FROM {ref(AUTHORITY, table)} a INNER JOIN {ref(PRODUCTION, table)} p "
           f"ON {DATA.match('a', 'p', keys)} {authority_base_join('p')} WHERE a.revision>p.revision "
           "OR (a.revision=p.revision AND NOT (BINARY a.payload <=> BINARY p.payload "
           "AND a.base_version_id <=> COALESCE(p.base_version_id,c.version_id) "
           "AND a.base_release <=> COALESCE(p.base_release,p.authority_base_release))))")
    yield ("工作稿的权威精确基准",
           f"NOT EXISTS(SELECT 1 FROM {ref(PRODUCTION, table)} p {authority_base_join('p')} "
           "WHERE p.authority_base_id IS NOT NULL AND c.version_id IS NULL)")
    yield ("助手回合版本",
           f"NOT EXISTS(SELECT 1 FROM {ref(ASSISTANT, 'assistant_turn')} s WHERE s.answer_format NOT IN ('V1','V2') "
           "OR (s.answer_format='V2' AND (s.answer->'$.sequence' IS NULL "
           "OR JSON_TYPE(s.answer->'$.sequence') NOT IN ('INTEGER','UNSIGNED INTEGER') "
           "OR CAST(s.answer->>'$.sequence' AS SIGNED)<1)))")


def recovery_limits(db):
    expressions = {
        "nativeAssistantAnswers": f"SELECT COUNT(*) FROM {ref(ASSISTANT, 'assistant_turn')} WHERE answer_format='V2'",
        "supersededDraftImages": f"SELECT COUNT(*) FROM {ref(PRODUCTION, 'draft_illustration')} WHERE superseded_by IS NOT NULL",
        "activeExternalAccountsWithoutV1Password":
            f"SELECT COUNT(*) FROM {ref(AUTHORITY, 'account')} WHERE status='ACTIVE' AND password_hash IS NULL",
        "v2ScopedGrants":
            f"SELECT COUNT(*) FROM {ref(AUTHORITY, 'workspace_grant')} WHERE role_code NOT IN ('ADMIN','READER') OR domain_code<>'*'",
    }
    return dict(zip(expressions, map(int, db.sql(";\n".join(expressions.values()))), strict=True))


def project_v1(db):
    proposals = mapped_selects(db)
    initial_checks = list(exact_backup_checks(db))
    values = db.sql(";\n".join("SELECT " + check for _, check in initial_checks))
    failed = [label for (label, _), value in zip(initial_checks, values, strict=True) if value != "1"]
    require(not failed, f"反向合并输入冲突 {', '.join(failed)}")
    db.empty(ROLLBACK, create=True)
    # 使用原 R81 装载包的建表语句及外键，独立构造候选；失败不更改 V2 快照和 V1 截止库。
    with tempfile.TemporaryFile() as ddl:
        db.dump(CUTOFF, sorted(DATA.SHAPE), ddl, ddl_only=True)
        ddl.seek(0)
        db.load(ROLLBACK, ddl)
    statements = [f"USE {ident(ROLLBACK)}", DATA.CHANGE_GUARD_SQL, "START TRANSACTION", "SET FOREIGN_KEY_CHECKS=0"]
    validation = []
    for table, query in sorted(proposals.items()):
        columns = db.columns(CUTOFF, table)
        names = ",".join(map(ident, columns))
        target = ref(ROLLBACK, table)
        statements.append(f"INSERT INTO {target} ({names}) {query}")
        keys = DATA.primary_columns(columns)
        equality = DATA.match("t", "m", keys) + " AND " + DATA.match("t", "m", columns, exact=True)
        validation.append(f"NOT EXISTS(SELECT 1 FROM ({query}) m WHERE NOT EXISTS("
                          f"SELECT 1 FROM {target} t WHERE {equality})) "
                          f"AND (SELECT COUNT(*) FROM {target})=(SELECT COUNT(*) FROM ({query}) expected)")
    statements.append("SET FOREIGN_KEY_CHECKS=1")
    # 历史素材标识存于审核 JSON，物理外键不会验证这些版本引用。
    review_images = (
        f"NOT EXISTS(SELECT 1 FROM {ref(ROLLBACK, 'editor_review')} r "
        "JOIN JSON_TABLE(r.asset_ids,'$[*]' COLUMNS (asset_id CHAR(36) PATH '$' ERROR ON ERROR)) m "
        f"WHERE NOT EXISTS(SELECT 1 FROM {ref(ROLLBACK, 'draft_illustration')} i "
        "WHERE i.workspace_id=r.workspace_id AND i.author_account_id=r.author_account_id "
        "AND i.draft_id=r.draft_id AND i.id=m.asset_id))"
    )
    statements.extend(f"INSERT INTO change_guard VALUES ({check})"
                      for check in [*validation, *db.foreign_key_checks(ROLLBACK), review_images])
    statements.append("COMMIT")
    db.sql(";\n".join(statements))
    counts = recovery_limits(db)
    rekeyed_audit = db.sql(f"SELECT COUNT(*) FROM {ref(PRODUCTION, 'audit_event')} p WHERE {production_audit_delta()}")
    return {"rollbackSchema": ROLLBACK, "verifiedTables": len(proposals), "historicalReviewImagesVerified": True,
            "rekeyedProductionAuditRows": int(rekeyed_audit[0]), "v1RepresentationLimits": counts}


def export_v1(db, archive):
    with tempfile.TemporaryFile() as raw:
        db.dump(ROLLBACK, (), raw)
        raw.seek(0)
        expected = DATA.dump_digest(raw)
        raw.seek(0)
        with archive.open("xb") as output, gzip.GzipFile(fileobj=output, mode="wb", mtime=0) as compressed:
            shutil.copyfileobj(raw, compressed, 2**20)
    with gzip.open(archive, "rb") as stream:
        require(DATA.dump_digest(stream) == expected, "导出的 V1 恢复件与域合并候选不一致")
    return {"sha256": DATA.sha(archive), "tables": len(expected), "bytes": archive.stat().st_size}


def prepare_v1(args):
    contents, source, dumps, resources = verify(args)
    require(args.project != source["project"], "必须在独立的隔离 MySQL 恢复，不能接触封存源")
    db = DATA.Mysql(args.project)
    require(db.sql("SELECT @@server_uuid") != [source["checkpoint"]["serverUuid"]], "不能在原 MySQL 上构建回退")
    storage = args.bundle / "database"
    # 先使用同一封存包的 restore 恢复八库。本步骤复查每个表摘要后才读取其业务数据。
    for schema, receipt in dumps.items():
        DATA.verify_restored_schema(db, schema, storage / f"{schema}.sql.gz", receipt["tables"])
    cutoff = args.bundle / "v1-cutoff.sql.gz"
    db.empty(CUTOFF, create=True)
    DATA.import_archive(db, CUTOFF, cutoff, contents["v1CutoffSha256"], source=True)
    result = project_v1(db)
    if args.v1_archive:
        result["v1Archive"] = export_v1(db, args.v1_archive)
    db.assert_quiet()
    return bundle_result(args.bundle, source, dumps, resources) | result | {"project": args.project}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--bundle", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    actions = parser.add_subparsers(dest="action", required=True)
    command = actions.add_parser("seal")
    for name in ("database", "database-receipt", "candidate", "cutoff", "media"):
        command.add_argument("--" + name, required=True, type=Path)
    command.add_argument("--candidate-sha256", required=True)
    command.add_argument("--cutoff-sha256", required=True)
    command.add_argument("--governance", type=Path)
    command = actions.add_parser("verify")
    command.add_argument("--bundle-sha256", required=True)
    command = actions.add_parser("prepare-v1")
    command.add_argument("--bundle-sha256", required=True)
    command.add_argument("--project", required=True)
    command.add_argument("--v1-archive", type=Path)
    args = parser.parse_args()
    os.umask(0o077)
    try:
        with args.output.open("x", encoding="utf-8") as output:
            try:
                if args.action == "seal":
                    receipt = seal(args)
                elif args.action == "prepare-v1":
                    receipt = prepare_v1(args)
                else:
                    _, database, dumps, resources = verify(args)
                    receipt = bundle_result(args.bundle, database, dumps, resources)
                receipt["status"] = "pass"
            except (OSError, ValueError, KeyError, TypeError, subprocess.TimeoutExpired) as error:
                receipt = {"status": "failed", "error": str(error), "formalWriteHandoff": False}
            json.dump({"action": args.action, **receipt}, output, ensure_ascii=False, indent=2)
            output.write("\n")
    except OSError as error:
        parser.exit(1, f"恢复报告无法写入 · {error}\n")
    if receipt["status"] != "pass":
        parser.exit(1, f"写后恢复准备受阻 · {receipt['error']}\n")


if __name__ == "__main__":
    main()
