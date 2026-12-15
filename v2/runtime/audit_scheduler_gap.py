"""仅复核 2026-12-14 台北时间 XXL-JOB 中断。只读本地正式实例，不登记或重放任务。"""

import hashlib
import json
import re
import subprocess
import sys
import uuid
from collections import Counter
from datetime import datetime, timezone

START = "2026-12-13 20:32:00"
END = "2026-12-15 00:53:42"
INTERVAL = f">= '{START}' AND {{}} < '{END}'"
R83 = "2b73b0c7-6fc4-4a32-8a1a-e4f01b775779"
TASK_DB = "bizatlas_v2_reconciliation_acceptance"
LOG_DB = "bizatlas_v2_xxl_job"
CAT_DB = "bizatlas_v2_catalog"


def execute(service, command, data=""):
    """命令只在本地容器读取运行时凭据，失败不回显命令输出。"""
    result = subprocess.run(
        ["docker", "--context", "colima-bizatlas-v2-local", "exec", "-i",
         f"bizatlas-v2-formal-{service}-1", "sh", "-ec", command],
        input=data.encode(), capture_output=True, timeout=60)
    if result.returncode:
        raise RuntimeError(f"{service} 只读探测失败")
    return result.stdout.decode()


def query(sql):
    result = execute("mysql",
                     'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --default-character-set=utf8mb4 '
                     '-uroot -NBr bizatlas_v2_governance_sandbox_acceptance',
                     "SET time_zone='+00:00'; START TRANSACTION WITH CONSISTENT SNAPSHOT, READ ONLY;\n"
                     + sql + ";\nROLLBACK;\n")
    return [line.split("\t") for line in result.splitlines()]


def check(condition, message):
    if not condition:
        raise ValueError(message)


def fingerprint(value):
    return hashlib.sha256(json.dumps(value, ensure_ascii=False, sort_keys=True,
                                     separators=(",", ":")).encode()).hexdigest()


def compare(name, expected, actual):
    # 保留重复行，避免集合去重掩盖多投。私有回执只记录摘要与差异数量。
    left, right = (Counter(map(fingerprint, rows)) for rows in (expected, actual))
    return {name: {"expected": len(expected), "actual": len(actual),
                   "missing": sum((left - right).values()), "extra": sum((right - left).values()),
                   "expectedSha256": fingerprint(sorted(left.elements())),
                   "actualSha256": fingerprint(sorted(right.elements()))}}


def incident():
    rows = query(f"""
        SELECT id,job_id,trigger_time,trigger_code,handle_code,executor_param
        FROM {LOG_DB}.xxl_job_log WHERE id BETWEEN 15884 AND 15887 ORDER BY id;
        SELECT COUNT(*) FROM {LOG_DB}.xxl_job_log WHERE trigger_time {INTERVAL.format('trigger_time')};
        SELECT COUNT(*),(SELECT COUNT(*) FROM {TASK_DB}.reference_inbox),
            (SELECT COUNT(*) FROM {TASK_DB}.reference_reconciliation) FROM {TASK_DB}.reference_inbox_failure;
        SELECT o.request_id,o.published_at IS NOT NULL,i.received_at IS NOT NULL,
            r.release_no,r.expected_modules,r.indexed_modules,r.matched_modules,r.completed_at
        FROM {TASK_DB}.reference_outbox o LEFT JOIN {TASK_DB}.reference_inbox i USING(request_id)
          LEFT JOIN {TASK_DB}.reference_reconciliation r USING(request_id)
        """)
    check([row[1] for row in rows[:4]] == ["2", "1", "1", "2"]
          and rows[1][2] == "2026-12-13 20:31:49" and rows[2][2] == END
          and rows[1][5] == rows[2][5] == "daily-r81"
          and all(row[3:5] == ["200", "200"] for row in rows[:4]), "中断边界缺失或变更")
    tasks = {row[0]: row[1:] for row in rows[6:]}
    check(list(map(int, rows[5][1:])) == [sum(t[1] == "1" for t in tasks.values()), len(tasks)],
          "存在无对应投递记录的消费或对账数据")
    first, last = (int(datetime.fromisoformat(t).replace(tzinfo=timezone.utc).timestamp()) // 900
                   for t in (START, END))

    def key(slot):
        # 对应历史 Java UUID.nameUUIDFromBytes，不能用带命名空间的 uuid3。
        digest = hashlib.md5(f"daily-r81:{slot}".encode(), usedforsecurity=False).digest()
        return str(uuid.UUID(bytes=digest, version=3))

    slots = [{"utc": datetime.fromtimestamp(900 * s, timezone.utc).isoformat(),
              "requestId": key(s), "registered": key(s) in tasks} for s in range(first + 1, last)]
    check(all(tasks.get(key(s), [])[2:6] == ["81", "175", "175", "175"] for s in (first, last)), "前后两个已登记窗口未命中")
    pending = sum(t[:2] != ["1", "1"] or "NULL" in t for t in tasks.values())
    different = sum(t[-1] != "NULL" and (t[3] != t[4] or t[3] != t[5]) for t in tasks.values())
    return {"startUTC": START, "nextDispatchUTC": END, "logEdges": rows[:4],
            "triggersDuringGap": int(rows[4][0]), "inboxFailures": int(rows[5][0]),
            "registeredTotal": len(tasks), "pending": pending, "different": different,
            "edgeResults": [tasks[key(s)] for s in (first, last)],
            "unregistered": sum(not s["registered"] for s in slots), "windows": slots}


def publication():
    rows = query(f"""
        SELECT m.sequence_no,m.id,p.epoch,m.withdrawn_at IS NULL,p.updated_at
        FROM release_head h JOIN workspace w ON h.workspace_id=w.id
          JOIN release_manifest m ON m.id=h.manifest_id AND m.workspace_id=h.workspace_id
          AND m.channel=h.channel JOIN policy_clock p ON p.id=1
        WHERE w.workspace_key='reference' AND h.channel='EXPLORE';
        SELECT (SELECT COUNT(*) FROM audit_event WHERE created_at {INTERVAL.format('created_at')}),
          (SELECT COUNT(*) FROM release_manifest WHERE created_at {INTERVAL.format('created_at')}),
          (SELECT COUNT(*) FROM release_manifest WHERE withdrawn_at {INTERVAL.format('withdrawn_at')}),
          (SELECT COUNT(*) FROM exploration_batch_outbox WHERE created_at {INTERVAL.format('created_at')}),
          (SELECT COUNT(*) FROM exploration_batch_outbox WHERE published_at IS NULL),
          (SELECT COUNT(*) FROM governance_outbox WHERE published_at IS NULL);
        SELECT a.action_code,a.created_at FROM audit_event a
          WHERE a.action_code LIKE 'EXPLORATION_BATCH_%' AND a.details->>'$.candidateRelease'='83'
          ORDER BY a.id;
        SELECT e.event_type,e.created_at,e.published_at,i.component,i.row_count,LOWER(HEX(i.input_sha)),
            r.input_sha=i.input_sha AND r.row_count=i.row_count AND r.confirmed_at<'{START}'
            AND e.broker_message_id IS NOT NULL AND e.published_at<'{START}'
            AND i.input_sha=UNHEX(SHA2(i.payload,256))
        FROM exploration_batch_outbox u JOIN exploration_batch_outbox e
          ON e.event_id IN (u.event_id,u.prepared_event_id)
          JOIN exploration_batch_projection_input i ON i.event_id=u.prepared_event_id
          LEFT JOIN exploration_batch_projection_receipt r ON r.event_id=e.event_id AND r.component=i.component
        WHERE u.event_id='{R83}' ORDER BY e.created_at,i.component
        """)
    check(len(rows) == 12 and rows[0][:4] == ["83", "86", "83", "1"] and rows[0][4] < START, "发行头或水位已变化")
    check([r[0] for r in rows[2:4]] == ["EXPLORATION_BATCH_PREPARE", "EXPLORATION_BATCH_PUBLISH"]
          and [(r[0], r[3]) for r in rows[4:]] == [
              (event, component) for event in ("ExplorationBatchPrepared.v1", "ExplorationBatchPublished.v1")
              for component in ("catalog", "graph", "media", "search")]
          and all(r[-1] == "1" for r in rows[4:]), "发行记录或回执异常")
    return {"head": rows[0], "incidentCounts": dict(zip(
        ["audits", "created", "withdrawn", "batchEvents", "batchPendingNow", "governancePendingNow"],
        map(int, rows[1]))), "audit": rows[2:4], "receipts": rows[4:]}


def sources():
    rows = query(f"""
        SELECT i.component,LOWER(HEX(i.input_sha)),HEX(i.payload)
        FROM exploration_batch_outbox u JOIN exploration_batch_projection_input i
          ON i.event_id=u.prepared_event_id WHERE u.event_id='{R83}';
        SELECT 'batch',LOWER(HEX(b.payload_sha)),HEX(b.payload) FROM exploration_batch_review b
          JOIN exploration_batch_outbox u ON u.batch_id=b.id WHERE u.event_id='{R83}'
          AND b.status='APPROVED' AND b.candidate_sequence=83 AND b.workspace_id=1
        """)
    data, hashes = {}, {}
    for name, digest, raw in rows:
        blob = bytes.fromhex(raw)
        check(hashlib.sha256(blob).hexdigest() == digest, "权威载荷摘要不匹配")
        data[name], hashes[name] = json.loads(blob), digest
    check(len(data) == 5, "权威输入不完整")
    return data, hashes


def documents(sql):
    return [json.loads(row[0]) for row in query(sql)]


def search(index, query_string):
    response = json.loads(execute("elasticsearch",
        """printf 'user = "elastic:%s"\\n' "$ELASTIC_PASSWORD" | curl -q --noproxy localhost -fsS -K - --max-time 30 """
        f"'http://localhost:9200/{index}/_search?size=4000&track_total_hits=true&q={query_string}'"))
    hits = response["hits"]
    check(not response["timed_out"] and response["_shards"]["failed"] == 0
          and hits["total"] == {"value": len(hits["hits"]), "relation": "eq"}, "全文读回不完整")
    return [{**h["_source"], "_id": h["_id"]} for h in hits["hits"]]


def graph(digest):
    statement = """MATCH (m:GovernedReferenceRelease {key:'daily:83',epoch:83,digest:$digest})
        MATCH (a:GovernedReferenceNode)-[r:GOVERNED_REFERENCE_RELATION]->(b:GovernedReferenceNode)
        WHERE a.key STARTS WITH m.generation + ':' AND b.key STARTS WITH m.generation + ':'
        RETURN r.ref,a.ref,b.ref LIMIT 3000"""
    # 镜像只有 wget，避免凭据进入其命令行。仅在容器内用 Bash 内建命令访问回环地址。
    response = execute("neo4j", r"""exec bash -ec '
        body=$(cat)
        auth=$(printf "%s" "$NEO4J_AUTH" | sed "s|/|:|" | base64 -w0)
        exec 3<>/dev/tcp/127.0.0.1/7474
        printf "POST /db/neo4j/tx/commit HTTP/1.0\r\nHost: localhost\r\nAuthorization: Basic %s\r\nContent-Type: application/json\r\nContent-Length: %d\r\nConnection: close\r\n\r\n%s" "$auth" "${#body}" "$body" >&3
        cat <&3'""", json.dumps({"statements": [{"statement": statement, "parameters": {"digest": digest}}]}))
    header, _, body = response.partition("\r\n\r\n")
    check(header.startswith("HTTP/1.1 200 "), "图谱查询被拒绝")
    result = json.loads(body)
    check(not result["errors"], "图谱读回失败")
    return [dict(zip(("ref", "source", "target"), r["row"])) for r in result["results"][0]["data"]]


def images(media):
    digests = [row["sha256"] for row in media]
    check(all(re.fullmatch("[0-9a-f]{64}", d) for d in digests), "素材摘要异常")
    return execute("minio", r"""
        set -o pipefail
        while read -r digest; do
            printf 'user = "%s:%s"\n' "$MINIO_ROOT_USER" "$MINIO_ROOT_PASSWORD" |
              curl -q --noproxy localhost -fsS -K - --max-time 5 --aws-sigv4 "aws:amz:us-east-1:s3" \
              "http://localhost:9000/bizatlas-v2-daily/reference/png/$digest.png" | sha256sum
        done""", "\n".join(digests) + "\n").splitlines()


def audit():
    before = publication()
    gap = incident()
    data, hashes = sources()
    results = {}
    batch = data["batch"]
    results.update(compare("catalogInput", [batch["catalog"]], data["catalog"]))
    results.update(compare("mediaInput", batch["media"], data["media"]))
    cards = documents("""
        SELECT JSON_OBJECT('knowledgeId',k.stable_id,'version',v.version_no,'inputSha256',LOWER(HEX(d.input_sha)),
            'title',d.title,'indexedText',LEFT(d.search_text,65536),'truncated',CHAR_LENGTH(d.search_text)>65536)
        FROM release_card r JOIN knowledge_item k ON k.id=r.item_id
          JOIN knowledge_version v ON v.id=r.version_id AND v.item_id=k.id AND v.state<>'WITHDRAWN'
          JOIN search_document d ON d.version_id=v.id AND BINARY d.title=BINARY v.title WHERE r.manifest_id=86""")
    for c in cards:
        c["truncated"] = bool(c["truncated"])
    results.update(compare("searchInput", cards, data["search"]))
    indexed = search("bizatlas-v2-knowledge-daily", "sequence:83")
    results.update(compare("searchMarker", [dict(_id="batch-release-83", workspace="reference",
        sequence=83, version=1, knowledgeId="projection.exploration-batch", state="BATCH_PUBLISHED",
        policyEpoch=83, eventId=hashes["batch"], inputSha256=hashes["search"])],
        [c for c in indexed if c["state"] != "BATCH_DOCUMENT"]))
    results.update(compare("searchIndex", [dict(c, sequence=83, eventId=hashes["search"],
        _id="batch-83-" + hashes["search"] + "-" + c["knowledgeId"], state="BATCH_DOCUMENT",
        workspace="reference") for c in cards], [c for c in indexed if c["state"] == "BATCH_DOCUMENT"]))
    edges = documents("""
        SELECT JSON_OBJECT('ref',CONCAT(r.stable_id,'@',r.version_no),'source',CONCAT(a.stable_id,'@',s.version_no),
            'target',CONCAT(b.stable_id,'@',t.version_no)) FROM release_relation e
          JOIN relation_version r ON r.id=e.relation_id AND r.state<>'WITHDRAWN' AND r.assertion_sha=e.assertion_sha
          JOIN knowledge_version s ON s.id=r.source_vid JOIN knowledge_item a ON a.id=s.item_id
          JOIN knowledge_version t ON t.id=r.target_vid JOIN knowledge_item b ON b.id=t.item_id
          JOIN release_card sc ON sc.version_id=s.id AND sc.manifest_id=e.manifest_id
          JOIN release_card tc ON tc.version_id=t.id AND tc.manifest_id=e.manifest_id WHERE e.manifest_id=86""")
    results.update(compare("graphInput", edges, data["graph"]))
    results.update(compare("graphEdges", edges, graph(hashes["graph"])))
    modules = []
    for key, topic in batch["catalog"]["topics"].items():
        for group in topic.get("moduleGroups", []):
            for module in group["modules"]:
                summary = next(t for t in (module.get("definition"), module.get("description"), topic["scope"])
                               if t and t.strip())
                modules.append(dict(key=module["key"], topic=key, title=module["title"], summary=summary))
    old = json.loads(execute("projection-reconciliation", "cat /run/bizatlas/catalog.json"))
    check(old["sequence"] == 81, "历史冻结目录已变化")
    for version, entries, digest in [(81, old["modules"], old["sourceSha256"]), (83, modules, hashes["catalog"])]:
        check(re.fullmatch("[0-9a-f]{64}", digest), "目录摘要异常")
        results.update(compare(f"catalogR{version}", entries, documents(f"""
            SELECT JSON_OBJECT('key',module_key,'topic',topic_key,'title',title,'summary',summary)
            FROM {CAT_DB}.catalog_module JOIN {CAT_DB}.catalog_release USING(release_no)
            WHERE release_no={version} AND retired=0 AND source_sha256='{digest}'""")))
    results.update(compare("legacyIndex", [dict(_id=m["key"], moduleKey=m["key"], title=m["title"], topic=m["topic"],
                   summary=m["summary"], sequence=81, sourceSha256=old["sourceSha256"]) for m in old["modules"]],
                   search("bizatlas-v2-daily-reference-r81-fa18286bc6ba-a51802bfd9", "*")))
    reading, = documents("""
        SELECT JSON_EXTRACT(c.payload,'$.reading') FROM release_collection r JOIN collection_version c
          ON c.id=r.collection_id WHERE r.manifest_id=86 AND c.collection_key='design.reference'
          AND c.state<>'WITHDRAWN'""")
    bindings = []
    for item in data["media"]:
        image = reading[f'{item["knowledgeId"]}@{item["version"]}']["example"]["illustration"]
        bindings.append(dict(item, sequence=83, assetId=image["assetId"], sha256=image["sha256"]))
    results.update(compare("mediaBindings", bindings, data["media"]))
    verified = images(data["media"])
    results.update(compare("objectBytes", [[i, m["sha256"]] for i, m in enumerate(data["media"])],
                           [[i, line.split()[0]] for i, line in enumerate(verified)]))
    check(before == publication() and hashes == sources()[1], "读取期间发行或权威输入变化")
    ok = (not any(before["incidentCounts"].values()) and not gap["pending"] and not gap["different"]
          and not gap["inboxFailures"] and not gap["triggersDuringGap"] and gap["unregistered"] == 112
          and all(r["expected"] and not r["missing"] and not r["extra"] for r in results.values()))
    return {"capturedUTC": datetime.now(timezone.utc).isoformat(), "publication": before,
            "inputs": hashes, "checks": results, "gap": gap, "currentMatchAndGapConfirmed": ok}


if __name__ == "__main__":
    report = audit()
    print(json.dumps(report, ensure_ascii=False, indent=2))
    sys.exit(0 if report["currentMatchAndGapConfirmed"] else 1)
