"""正式调度只读采样，原始 JVM 文件只在内存中筛选数值，不保存参数或凭据。"""
import argparse
import json
import os
import struct
import subprocess
import time
from pathlib import Path

ADMIN = "bizatlas-v2-formal-xxl-job-1"
MYSQL = "bizatlas-v2-formal-mysql-1"
SAMPLE = r"""
set -e
cd /sys/fs/cgroup
for name in current max peak; do echo "$name $(cat memory.$name)"; done
grep -E '^(anon|file|kernel) ' memory.stat
grep -v "^max " memory.events
for p in /proc/[0-9]*; do
  [ "$(cat "$p/comm" 2>/dev/null)" = java ] || continue
  awk '/^(VmRSS|RssAnon|Threads):/{print $1,$2}' "$p/status"
  echo startTicks $(cut -d' ' -f22 "$p/stat")
  awk '/^[0-9a-f]+-/ {x=$2=="rwxp"; split($1,addr,"-"); high=length(addr[1])>12 || (length(addr[1])==12 && substr(addr[1],1,1)~/[89a-f]/)}
       /^Rss:/ {if(x) a+=$2; if(high) b+=$2} END {print "execWritableKiB",a+0; print "highKiB",b+0}' "$p/smaps"
  echo PERF
  cat /tmp/hsperfdata_*/${p##*/} 2>/dev/null || true
  exit
done
exit 1
"""


def docker(*args):
    return subprocess.run(["docker", *args], capture_output=True, timeout=12, check=True).stdout


def perf(data):
    # HotSpot PerfData v2，小端。仅读取 SerialGC 空间和已登记的 long 计数器。
    if data[:8] != bytes.fromhex("cafec0c001020001"):
        raise ValueError("PerfData")
    offset, count = struct.unpack_from("<ii", data, 24)
    if not 0 < count < 4096:
        raise ValueError("counter count")
    values = {}
    for _ in range(count):
        length, key, _, kind, _, _, _, value = struct.unpack_from("<iii4Bi", data, offset)
        name = data[offset + key:data.index(0, offset + key)].decode()
        if kind == ord("J") and name.startswith(("sun.gc.", "java.threads.")):
            values[name] = struct.unpack_from("<q", data, offset + value)[0]
        offset += length
    return dict(heap=sum(v for k, v in values.items() if ".space." in k and k.endswith(".used")),
                committed=sum(values[f"sun.gc.generation.{i}.capacity"] for i in (0, 1)),
                old=values["sun.gc.generation.1.space.0.used"], meta=values["sun.gc.metaspace.used"],
                fullGC=values["sun.gc.collector.1.invocations"], threads=values["java.threads.live"])


def memory():
    header, data = docker("exec", ADMIN, "sh", "-c", SAMPLE).split(b"PERF\n", 1)
    result = {k.rstrip(":"): int(v) for k, v in (row.split() for row in header.decode().splitlines())}
    try:
        result.update(perf(data))
    except (KeyError, ValueError, struct.error):
        result["perfUnavailable"] = True
    return result


def append(path, value):
    with path.open("a") as out:
        print(json.dumps(value, sort_keys=True), file=out)


# 以数据库时钟为准，覆盖两个作业。短窗口保留已恢复的失败，避免漏掉采样间的单次故障。
SQL = """
START TRANSACTION READ ONLY;
SELECT COUNT(DISTINCT j.executor_handler),
 COUNT(DISTINCT IF(l.handle_code=200 AND l.trigger_code=200
 AND l.trigger_time>=UTC_TIMESTAMP()-INTERVAL 180 SECOND,j.executor_handler,NULL)),
 COALESCE(SUM(l.trigger_code NOT IN (0,200) OR l.handle_code NOT IN (0,200)
 OR (l.handle_code=0 AND l.trigger_time<UTC_TIMESTAMP()-INTERVAL 180 SECOND)),0),
 COALESCE(SUM(l.handle_msg LIKE '%RECONCILIATION_SCHEDULED_DIVERGENCE%'),0)
FROM xxl_job_info j JOIN xxl_job_group g ON g.id=j.job_group
LEFT JOIN xxl_job_log l ON l.job_id=j.id AND l.trigger_time>=UTC_TIMESTAMP()-INTERVAL 5 MINUTE
WHERE g.app_name='bizatlas-v2-projection-reconciliation' AND j.trigger_status=1
 AND j.executor_handler IN ('referenceReconciliationDispatch','referenceReconciliationConsume');
USE bizatlas_v2_reconciliation_acceptance;
SELECT COALESCE(TIMESTAMPDIFF(SECOND,MAX(completed_at),UTC_TIMESTAMP()),999999),
 COALESCE(SUM(completed_at>=UTC_TIMESTAMP()-INTERVAL 20 MINUTE AND
  (indexed_modules<>expected_modules OR matched_modules<>expected_modules)),0)
FROM reference_reconciliation;
SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()
 AND table_name='publication_reconciliation';
COMMIT;
"""
BATCH = """
SELECT COALESCE(TIMESTAMPDIFF(SECOND,MAX(IF(p.state='MATCHED' AND p.command_id IS NULL
 AND p.manifest_id=h.manifest_id AND p.event_id=h.event_id AND p.head_epoch=h.head_epoch,
 p.completed_at,NULL)),UTC_TIMESTAMP()),999999),
 COALESCE(SUM(p.state='DIVERGENT'),0),COALESCE(SUM(p.state='FAILED'),0),
 COUNT(DISTINCT h.manifest_id), COUNT(h.event_id),COALESCE(MIN(h.verified_components),0)
FROM bizatlas_v2_governance_sandbox_acceptance.reconciliation_head h
LEFT JOIN publication_reconciliation p ON p.created_at>=UTC_TIMESTAMP()-INTERVAL 25 MINUTE;
"""


def query(sql):
    command = 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot -BN bizatlas_v2_xxl_job -e "$1"'
    return list(map(int, docker("exec", MYSQL, "sh", "-c", command, "watch", sql).split()))


def jobs():
    enabled, successful, failed, differences, age, mismatch, native = query(SQL)
    result = dict(enabled=enabled, successful=successful, failed=failed, differences=differences + mismatch,
                  age=age)
    if native:
        age, differences, failed, heads, events, verified = query("USE bizatlas_v2_reconciliation_acceptance; START TRANSACTION READ ONLY;"
                                         + BATCH + "COMMIT;")
        result.update(batchAge=age, batchFailed=failed, batchDifferences=differences,
                      headInvalid=heads != 1 or (events > 0 and verified != 4), native=bool(events))
    return result


def conditions(row):
    flags = {"ADMIN_DOWN": not row.get("http"), "DB_DOWN": "enabled" not in row,
             "SAMPLER": "current" not in row or bool(row.get("perfUnavailable"))}
    if "current" in row:
        flags["MEMORY_80"] = row["current"] >= .8 * row["max"]
        flags["MEMORY_90"] = row["current"] >= .9 * row["max"]
    if "enabled" in row:
        flags["STALLED"] = row["enabled"] != 2 or row["successful"] != 2
        flags["TASK_FAILURE"] = row["failed"] + row.get("batchFailed", 0) > 0
        flags["DIVERGENCE"] = (row["differences"] + row.get("batchDifferences", 0) > 0
                               or row.get("headInvalid", False))
        flags["RECEIPT_STALE"] = (row["batchAge"] if row.get("native") else row["age"]) > 1200
    return flags


def changes(row, state):
    # 数据源中断时保留原告警，只有再次实测才通知恢复。
    flags = conditions(row)
    if "enabled" in row:
        # 切版后给新任务两个正常消费周期，旧版回执不能盖住新任务迟迟未完成。
        if row.get("native") and row["batchAge"] == 999999:
            first = state.setdefault("missingSince", row["time"])
            if row["time"] - first < 120 and not state.get("RECEIPT_STALE"):
                flags["RECEIPT_STALE"] = False
        else:
            state.pop("missingSince", None)
    if "time" in state:
        flags["SAMPLE_GAP"] = row["time"] - state["time"] > 120
    if "startTicks" in row:
        if "startTicks" in state and row["startTicks"] != state["startTicks"]:
            # 进程替换是事件；HTTP 和作业恢复必须由各自的后续成功探针确认。
            yield dict(time=row["time"], status="EVENT", code="RESTART")
        state["startTicks"] = row["startTicks"]
    # 窗口过期或调度停摆不代表差异消失，至少要等一次新的周期成功和两个作业新回执。
    diff = flags.get("DIVERGENCE", False)
    for code in ("DIVERGENCE", "TASK_FAILURE"):
        if state.get(code) and not flags.get(code, True):
            if flags["STALLED"] or flags["RECEIPT_STALE"] or flags["ADMIN_DOWN"]:
                flags[code] = True
            elif code == "DIVERGENCE":
                age = row["batchAge"] if row.get("native") else row["age"]
                flags[code] = row["time"] - age <= state.get("lastDifference", 0)
    if diff:
        state["lastDifference"] = row["time"]
    state.setdefault("since", row["time"])
    state["time"] = row["time"]
    for name, active in flags.items():
        if state.get(name, False) != active:
            state[name] = active
            yield dict(time=row["time"], status="ALERT" if active else "RECOVERED", code=name)


def report(path, start=0):
    rows = [json.loads(line) for line in (path / "samples.jsonl").read_text().splitlines()]
    rows = [r for r in rows if r["time"] >= start]
    times = [r["time"] for r in rows]
    result = dict(samples=len(rows), spanSeconds=times[-1] - times[0],
                  maxGap=max((b-a for a, b in zip(times, times[1:])), default=0),
                  missing=sum("heap" not in r for r in rows), processes=len({r.get("startTicks") for r in rows}))
    for key in ("current", "anon", "file", "heap", "old", "meta", "threads", "fullGC", "execWritableKiB"):
        values = [r[key] for r in rows if key in r]
        if values:
            result[key] = dict(first=values[0], last=values[-1], peak=max(values))
    return result


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("directory", type=Path)
    parser.add_argument("--report", action="store_true")
    parser.add_argument("--notify", action="store_true", help="使用 macOS 本地通知，不外发")
    args = parser.parse_args()
    os.umask(0o077)
    path = args.directory
    if args.report:
        print(json.dumps(report(path), indent=2))
        return
    path.mkdir(parents=True, exist_ok=True)
    row = {"time": int(time.time())}
    for name, probe in (("memory", memory), ("jobs", jobs),
                        ("admin", lambda: {"http": docker("exec", ADMIN, "curl", "-sS", "--max-time", "9",
                          "-o", "/dev/null", "-w", "%{http_code}", "http://127.0.0.1:8080/auth/login") == b"200"})):
        try:
            row.update(probe())
        except (subprocess.SubprocessError, OSError, ValueError) as error:
            row[name + "Error"] = type(error).__name__
    append(path / "samples.jsonl", row)
    current = path / "state.json"
    state = json.loads(current.read_text()) if current.exists() else {}
    for event in changes(row, state):
        append(path / "events.jsonl", event)
        if args.notify:
            text = event["status"] + " " + event["code"]
            try:
                subprocess.run(["osascript", "-e", f'display notification "{text}" with title "BizAtlas XXL-JOB"'],
                               timeout=3, check=True)
            except (OSError, subprocess.SubprocessError):
                append(path / "events.jsonl", dict(time=row["time"], status="NOTIFY_ERROR", code=event["code"]))
    tmp = path / "state.tmp"
    tmp.write_text(json.dumps(state))
    tmp.replace(current)
    # 时间跨度达标时写出首份摘要，保留停机和缺测，禁止替代人工验收。
    summary = path / "first-day.json"
    if row["time"] - state["since"] >= 86400 and not summary.exists():
        tmp.write_text(json.dumps(report(path, state["since"]), indent=2))
        tmp.replace(summary)


if __name__ == "__main__":
    main()
