"""封存 V1 原制品，持久化日常 MySQL 停写边界，并在交接前恢复原进程。"""

import argparse
from contextlib import contextmanager
import ctypes
from datetime import datetime, timezone
import fcntl
from hashlib import file_digest
import json
import os
import re
from pathlib import Path
import shutil
import signal
import stat
import struct
import subprocess
import sys
import tempfile
import time
from urllib.parse import urlsplit


ROOT = Path(__file__).resolve().parents[2]
RUNTIME = ROOT / ".runtime"
FENCE = RUNTIME / "v1-write-fence"
PORTS = {"frontend": 15173, "backend": 18701}
DB_NAMES = ("bizatlas", "bizatlas_daily")
DB_PROJECT = "bizatlas-local"
DB_HOST_PORT = "33307"
WRITE_PRECHECK_VERSION = 2
SHA256 = re.compile(r"[0-9a-f]{64}")
RETAINED_ENV = {
    "PATH", "HOME", "USER", "LOGNAME", "TMPDIR", "LANG", "LC_ALL", "TZ", "JAVA_HOME",
    "JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS", "CLASSPATH", "NODE_OPTIONS",
    "NODE_PATH", "NODE_ENV",
}


def require(condition, problem):
    if not condition:
        raise ValueError(problem)


def now():
    return datetime.now(timezone.utc).isoformat(timespec="seconds")


def digest(path):
    with path.open("rb") as stream:
        return file_digest(stream, "sha256").hexdigest()


def save(path, value):
    # 先持久化内容再替换状态。进程中止后从磁盘和实际运行状态交叉核对。
    with tempfile.NamedTemporaryFile(mode="w", dir=path.parent, delete=False) as output:
        json.dump(value, output, ensure_ascii=False, indent=2)
        output.write("\n")
        output.flush()
        os.fsync(output.fileno())
    Path(output.name).replace(path)
    directory_sync(path.parent)


def directory_sync(path):
    fd = os.open(path, os.O_RDONLY)
    try:
        os.fsync(fd)
    finally:
        os.close(fd)


@contextmanager
def owned_lock(path):
    """拒绝重定向或共享锁文件，调用者按项目锁、源锁顺序取得锁。"""
    parent = path.parent.lstat()
    require(stat.S_ISDIR(parent.st_mode) and parent.st_uid == os.getuid() and not (parent.st_mode & 0o022),
            "迁移锁目录必须由本机操作者管理")
    descriptor = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_NOFOLLOW, 0o600)
    with os.fdopen(descriptor, "w") as lock:
        held = os.fstat(lock.fileno())
        require(stat.S_ISREG(held.st_mode) and held.st_uid == os.getuid()
                and held.st_nlink == 1 and not (held.st_mode & 0o077), "迁移锁必须是操作者私有的普通文件")
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        yield


def load(path):
    file = path.lstat()
    require(stat.S_ISREG(file.st_mode) and file.st_uid == os.getuid() and not (file.st_mode & 0o077),
            f"需要当前用户私有的文件 {path.name}")
    return json.loads(path.read_bytes())


def command(args, *, input=None, timeout=30):
    return subprocess.check_output(args, input=input, stderr=subprocess.PIPE, text=True, timeout=timeout)


def listeners(port):
    result = subprocess.run(["lsof", "-nP", f"-iTCP:{port}", "-sTCP:LISTEN", "-Fp"],
                            capture_output=True, text=True, timeout=10, check=False)
    require(result.returncode in (0, 1) and not result.stderr, f"无法核对端口 {port} 的进程")
    return {int(line[1:]) for line in result.stdout.splitlines() if line.startswith("p")}


def mac_process(pid):
    # 内核返回以 NUL 分隔的 argv 和环境，口令或路径中的空格仍可原样恢复。
    mib = (ctypes.c_int * 3)(1, 49, pid)  # CTL_KERN, KERN_PROCARGS2
    libc = ctypes.CDLL(None, use_errno=True)
    size = ctypes.c_size_t(1024 * 1024)
    raw = ctypes.create_string_buffer(size.value)
    if libc.sysctl(mib, len(mib), raw, ctypes.byref(size), None, 0) != 0:
        raise OSError(ctypes.get_errno(), "无法读取已登记 V1 进程")
    return parse_procargs(raw.raw[:size.value])


def parse_procargs(raw):
    argc = struct.unpack_from("i", raw)[0]
    executable, separator, values = raw[4:].partition(b"\0")
    require(separator and executable.startswith(b"/") and argc > 0, "V1 进程元数据不完整")
    values = values.lstrip(b"\0").split(b"\0")
    require(len(values) > argc, "V1 进程参数不完整")
    environ = {}
    for entry in values[argc:]:
        name, marker, value = entry.partition(b"=")
        if marker:
            key = os.fsdecode(name)
            if key in RETAINED_ENV or key.startswith(("BIZATLAS_", "VITE_", "SPRING_", "SERVER_")):
                environ.setdefault(key, os.fsdecode(value))
    return {"executable": os.fsdecode(executable), "argv": [os.fsdecode(item) for item in values[:argc]],
            "env": environ}


def running(role, pid):
    require(listeners(PORTS[role]) == {pid}, f"{role} 的监听进程与登记 PID 不符")
    cwd = command(["lsof", "-a", "-p", str(pid), "-d", "cwd", "-Fn"]).splitlines()
    require(f"n{ROOT}" in cwd, f"{role} 进程不属于本仓库")
    info = mac_process(pid)
    argv = info["argv"]
    if role == "backend":
        require(argv[1:] == ["-jar", ".runtime/bizatlas.jar"], "后端不是已运行的 V1 日常制品")
        jdbc = urlsplit(info["env"].get("BIZATLAS_JDBC_URL", "").removeprefix("jdbc:"))
        require((jdbc.hostname, jdbc.port, jdbc.path) == ("127.0.0.1", 33307, "/bizatlas_daily"),
                "V1 后端没有使用日常库")
        require(info["env"].get("BIZATLAS_ENABLE_SEED") == "false", "V1 回退制品应禁用重新灌数")
    else:
        require(argv[1:] == ["frontend/node_modules/vite/bin/vite.js", "preview", "--bypass-lock", "--port",
                             "15173", "--outDir", str(RUNTIME / "web-dist"), "--config",
                             "frontend/vite.config.ts", "frontend"], "前端不是已运行的 V1 日常制品")
    return info


class SourceMysql:
    """每次连接核对 Docker 上下文与日常容器的实际回环绑定。"""

    def __init__(self, context):
        endpoint = json.loads(command(["docker", "context", "inspect", context]))[0]["Endpoints"]["docker"]["Host"]
        require(endpoint.startswith("unix://"), "V1 仅允许本机 Docker 上下文")
        self.docker = ["docker", "--context", context]
        container = json.loads(command([*self.docker, "inspect", f"{DB_PROJECT}-mysql-1"]))[0]
        labels = container["Config"]["Labels"]
        binding = container["NetworkSettings"]["Ports"].get("3306/tcp")
        require(container["State"]["Running"] and labels.get("com.docker.compose.project") == DB_PROJECT
                and labels.get("com.docker.compose.service") == "mysql"
                and binding == [{"HostIp": "127.0.0.1", "HostPort": DB_HOST_PORT}],
                "容器标签、端口或运行状态与 V1 日常源不符")
        self.container = container["Id"]

    def entry(self, binary, *args):
        return [*self.docker, "exec", "-i", self.container, "sh", "-ec",
                'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec "$@"', "v1-cutover", binary, "-uroot", *args]

    def sql(self, query):
        return command(self.entry("mysql", "-NB"), input=query).splitlines()

    def state(self):
        row, = self.sql("SELECT @@server_uuid,@@global.read_only,@@global.super_read_only;")
        uuid, readonly, super_readonly = row.split("\t")
        persisted = self.sql("SELECT VARIABLE_VALUE FROM performance_schema.persisted_variables "
                             "WHERE VARIABLE_NAME='super_read_only';")
        return {"uuid": uuid, "readOnly": readonly, "superReadOnly": super_readonly, "persisted": persisted}

    def dump(self, bundle, name, args):
        path = bundle / name
        with path.open("xb") as output, tempfile.TemporaryFile() as stderr:
            mysql = subprocess.Popen(self.entry("mysqldump", "--single-transaction", "--quick",
                                      "--skip-lock-tables", "--no-tablespaces", "--set-gtid-purged=OFF",
                                      "--hex-blob", *args), stdout=subprocess.PIPE, stderr=stderr)
            zipper = None
            try:
                with mysql.stdout:
                    zipper = subprocess.Popen(["gzip", "-n"], stdin=mysql.stdout, stdout=output, stderr=stderr)
                compressed = zipper.wait(timeout=600) == 0
                exported = mysql.wait(timeout=30) == 0
                require(compressed and exported, "V1 MySQL 数据导出失败，保留失败文件")
            finally:
                for process in (zipper, mysql):
                    if process is not None and process.poll() is None:
                        process.terminate()
                        process.wait(timeout=10)
            output.flush()
            os.fsync(output.fileno())
        return {"file": name, "sha256": digest(path), "bytes": path.stat().st_size}


def files_under(root):
    paths = sorted(root.rglob("*"))
    require(not any(item.is_symlink() for item in paths), "回退制品目录包含符号链接")
    return [item for item in paths if item.is_file()]


def resume_inputs():
    return [RUNTIME / "bizatlas.jar", ROOT / "frontend/vite.config.ts", ROOT / "frontend/package-lock.json",
            *files_under(RUNTIME / "web-dist")]


def capture(args, mysql):
    require(not FENCE.exists(), "已进入 V1 停写窗口")
    source = mysql.state()
    require(source["readOnly"] == source["superReadOnly"] == "0" and source["persisted"] in ([], ["OFF"]),
            "日常源已有只读状态或不可还原的持久化配置")
    record = {"sourceAtCapture": source, "createdAt": now(), "dockerContext": args.docker_context,
              "repositoryCommit": command(["git", "-C", str(ROOT), "rev-parse", "HEAD"]).strip(), "launch": {}}
    for role in PORTS:
        pid = int((RUNTIME / f"{role}.pid").read_text())
        info = running(role, pid)
        record["launch"][role] = {"pid": pid, **info}
    args.bundle.mkdir(mode=0o700)
    archive = args.bundle / "artifacts"
    checks = {}
    for original in resume_inputs():
        rel = original.relative_to(ROOT)
        target = archive / rel
        target.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
        shutil.copyfile(original, target)
        checks[rel.as_posix()] = digest(target)
    require(".runtime/web-dist/index.html" in checks, "V1 日常网页制品缺失")
    record["artifactSha256"] = checks
    path = args.bundle / "capture.json"
    save(path, record)
    print(json.dumps({"capturedAt": record["createdAt"], "files": len(checks), "captureSha256": digest(path)}))


def validate(args, mysql):
    path = args.bundle / "capture.json"
    record = load(path)
    state = mysql.state()
    require(args.docker_context == record["dockerContext"] and state["uuid"] == record["sourceAtCapture"]["uuid"],
            "数据库已漂移，不能用此封存件操作")
    expected = record["artifactSha256"]
    require({p.relative_to(ROOT).as_posix(): digest(p) for p in resume_inputs()} == expected,
            "V1 当前制品与封存不符")
    require(all(digest(args.bundle / "artifacts" / path) == sha for path, sha in expected.items()),
            "V1 封存文件发生变化")
    return record, state


def checkpoint(args, *phases):
    entry = load(FENCE)
    require(entry["bundle"] == args.bundle.as_posix() and entry["phase"] in phases, "V1 切换窗口状态不允许此操作")
    require(entry["captureSha256"] == digest(args.bundle / "capture.json"), "窗口与封存件不符")
    return entry


def terminate(role, launch):
    pid = launch["pid"]
    current = listeners(PORTS[role])
    if not current:
        require(subprocess.run(["ps", "-p", str(pid)], stdout=subprocess.DEVNULL).returncode != 0,
                f"{role} 已关闭监听但进程仍在，请等待在途请求退出")
        return
    require(running(role, pid) == {key: value for key, value in launch.items() if key != "pid"},
            f"{role} 启动参数或环境已变更")
    os.kill(pid, signal.SIGTERM)
    for _ in range(80):
        if subprocess.run(["ps", "-p", str(pid)], stdout=subprocess.DEVNULL).returncode != 0:
            require(not listeners(PORTS[role]), f"{role} 端口出现新进程")
            return
        time.sleep(0.25)
    raise ValueError(f"{role} 尚未结束，保留已登记的停写状态")


def fence(args, mysql, record, state):
    if FENCE.exists():
        entry = checkpoint(args, "stopping", "fenced")
    else:
        require(state == record["sourceAtCapture"], "停写前数据库状态已变化")
        entry = {"bundle": args.bundle.as_posix(), "captureSha256": digest(args.bundle / "capture.json"),
                 "phase": "stopping", "startedAt": now()}
        save(FENCE, entry)
    for role, launch in record["launch"].items():
        terminate(role, launch)
    mysql.sql("SET PERSIST super_read_only=ON;")
    assert_fenced(mysql)
    save(FENCE, entry | {"phase": "fenced", "fencedAt": now(), "sourceDockerContext": record["dockerContext"],
                         "sourceDatabaseUuid": state["uuid"], "sourceBackendPid": record["launch"]["backend"]["pid"]})
    print("V1 进程已退出，日常 MySQL 已持久化停写")


def assert_fenced(mysql):
    state = mysql.state()
    require(state["readOnly"] == state["superReadOnly"] == "1" and state["persisted"] == ["ON"],
            "日常 MySQL 未处于持久化只读状态")
    require(not listeners(PORTS["backend"]), "V1 后端仍在监听")
    return state


def verify_live_fence(entry):
    """持有源锁时复核冻结文件与当前 V1 库，避免使用已重启或换卷的停写回执。"""
    snapshot = Path(entry["bundle"]) / entry["snapshot"]
    require(digest(snapshot) == entry["snapshotSha256"], "V1 最终快照回执变化")
    sealed = load(snapshot)
    require(sealed["captureSha256"] == entry["captureSha256"]
            and sealed["source"]["uuid"] == entry["sourceDatabaseUuid"], "V1 最终快照与记录的源实例不符")
    state = assert_fenced(SourceMysql(entry["sourceDockerContext"]))
    require(state == sealed["source"], "V1 现有数据库与正式停写快照不一致")
    pid = entry["sourceBackendPid"]
    require(type(pid) is int and pid > 0, "V1 原后端进程记录无效")
    process = subprocess.run(["ps", "-p", str(pid), "-o", "args="], capture_output=True, text=True, timeout=5)
    require(process.returncode in (0, 1) and not process.stderr
            and str(RUNTIME / "bizatlas.jar") not in process.stdout, "V1 原后端仍在运行或无法确认退出")
    return state


def final_snapshot(args, mysql):
    entry = checkpoint(args, "fenced")
    before = assert_fenced(mysql)
    # 两库快照作为恢复件，单库件供既有分域追平工具使用。
    stamp = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%S%fZ")
    all_data = mysql.dump(args.bundle, f"{stamp}-v1-all.sql.gz",
                          ("--routines", "--events", "--triggers", "--databases", *DB_NAMES))
    daily = mysql.dump(args.bundle, f"{stamp}-v1-daily.sql.gz",
                       ("--skip-comments", "--skip-dump-date", "--skip-add-drop-table", "--skip-triggers", DB_NAMES[1]))
    require(before == assert_fenced(mysql), "最终快照期间停写状态改变")
    path = args.bundle / f"{stamp}-snapshot.json"
    save(path, {"capturedAt": now(), "captureSha256": entry["captureSha256"], "source": before,
                "allDatabases": all_data, "dailyDatabase": daily})
    save(FENCE, entry | {"snapshot": path.name, "snapshotSha256": digest(path)})
    print(path)


def handoff(args, mysql):
    entry = checkpoint(args, "fenced", "handoff-ready")
    state = assert_fenced(mysql)
    snapshot = args.bundle / entry["snapshot"]
    require(digest(snapshot) == entry["snapshotSha256"], "最终快照回执变化")
    result = load(snapshot)
    require(result["source"] == state and result["captureSha256"] == entry["captureSha256"]
            and all(digest(args.bundle / result[key]["file"]) == result[key]["sha256"]
                    for key in ("allDatabases", "dailyDatabase")), "最终快照与当前停写边界不一致")
    receipt = args.web_receipt
    precheck_receipt = args.precheck_receipt
    require(receipt is not None and precheck_receipt is not None,
            "写入交接需要正式入口的只读发布及写入预检回执")
    web = load(receipt)
    web_sha = digest(receipt)
    require(web.get("project") == "bizatlas-v2-formal" and web.get("origin") == "http://127.0.0.1:15173"
            and web.get("writeConfigured") is False and len(listeners(PORTS["frontend"])) == 1,
            "V2 正式入口尚未在受控只读模式发布")
    precheck = load(precheck_receipt)
    require(precheck.get("schemaVersion") == WRITE_PRECHECK_VERSION and precheck.get("passed") is True
            and precheck.get("project") == web["project"] and precheck.get("origin") == web["origin"]
            and precheck.get("writeConfigured") is False and precheck.get("webReceiptSha256") == web_sha
            and precheck.get("sourceCaptureSha256") == entry["captureSha256"]
            and precheck.get("sourceSnapshotSha256") == entry["snapshotSha256"]
            and precheck.get("sourceDatabaseUuid") == state["uuid"]
            and SHA256.fullmatch(precheck.get("migrationReceiptSha256", "")),
            "正式写入预检与本次停写快照及入口不一致")
    command(["curl", "--noproxy", "*", "-fsS", "--max-time", "5", web["origin"] + "/healthz"], timeout=8)
    # V2 持有同一把锁记录写入意图后才确认交接。在此之前仍可停掉只读 V2，恢复原 V1。
    save(FENCE, entry | {"phase": "handoff-ready", "handoffReadyAt": now(), "webReceiptSha256": web_sha,
                        "precheckSha256": digest(precheck_receipt)})
    print("V1 保持持久停写，V2 可在同一窗口确认正式写权交接")


def resume(args, mysql, record):
    entry = checkpoint(args, "stopping", "fenced", "handoff-ready", "resuming")
    # 在移除数据库围栏前确认入口只属于本次启动的 V1 进程。
    current = {}
    for role in PORTS:
        pids = listeners(PORTS[role])
        require(len(pids) <= 1, f"{role} 端口归属不唯一")
        if pids:
            pid, = pids
            expected = {key: value for key, value in record["launch"][role].items() if key != "pid"}
            require(running(role, pid) == expected, f"{role} 端口由其他制品占用")
            current[role] = pid
    save(FENCE, entry | {"phase": "resuming"})
    old = record["sourceAtCapture"]
    persist = old["persisted"]
    require(persist in ([], ["OFF"]), "无法原样恢复历史 MySQL 持久化设置")
    restore_setting = "SET PERSIST super_read_only=OFF" if persist else "RESET PERSIST IF EXISTS super_read_only"
    mysql.sql("SET GLOBAL super_read_only=OFF; SET GLOBAL read_only=OFF; " + restore_setting + ";")
    require(mysql.state() == old, "V1 原 MySQL 状态尚未恢复")
    for role in ("backend", "frontend"):
        launch = record["launch"][role]
        pid = current.get(role)
        if pid is None:
            with (args.bundle / f"resumed-{role}.log").open("ab") as log:
                child = subprocess.Popen(launch["argv"], executable=launch["executable"], cwd=ROOT,
                                         env=launch["env"], stdout=log, stderr=subprocess.STDOUT,
                                         stdin=subprocess.DEVNULL, start_new_session=True)
            pid = child.pid
        (RUNTIME / f"{role}.pid").write_text(f"{pid}\n", encoding="ascii")
        route = "/actuator/health/readiness" if role == "backend" else "/api/v1/openapi.json"
        for _ in range(60):
            status = subprocess.run(["curl", "--noproxy", "*", "-fsS", "--max-time", "2",
                                     f"http://127.0.0.1:{PORTS[role]}{route}"], capture_output=True)
            if status.returncode == 0 and listeners(PORTS[role]) == {pid}:
                break
            time.sleep(0.5)
        else:
            raise ValueError(f"{role} 原制品未恢复健康，保留恢复现场")
    save(args.bundle / "resumed.json", {"at": now(), "captureSha256": entry["captureSha256"]})
    FENCE.unlink()
    directory_sync(RUNTIME)
    print("V1 原制品、入口和写入已恢复")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--bundle", type=Path, required=True, help="仓库 .runtime 下的独立私有窗口目录")
    parser.add_argument("--docker-context", default="desktop-linux")
    parser.add_argument("--web-receipt", type=Path, help="V2 正式启动器发布只读入口时生成的 web-published 回执")
    parser.add_argument("--precheck-receipt", type=Path, help="V2 正式启动器生成的 write-precheck.json")
    parser.add_argument("action", choices=("capture", "fence", "snapshot", "handoff", "resume"))
    args = parser.parse_args()
    os.umask(0o077)
    args.bundle = args.bundle.resolve()
    try:
        require(args.bundle.parent == RUNTIME and args.bundle.name.startswith("v2-cutover-"),
                "窗口目录须直接位于 .runtime，命名以 v2-cutover- 开头")
        if args.action != "capture":
            require(args.bundle.is_dir() and not (args.bundle.stat().st_mode & 0o077), "窗口目录必须为私有目录")
        with owned_lock(RUNTIME / "v1-cutover.lock"):
            mysql = SourceMysql(args.docker_context)
            if args.action == "capture":
                capture(args, mysql)
            else:
                record, state = validate(args, mysql)
                if args.action == "fence":
                    fence(args, mysql, record, state)
                elif args.action == "snapshot":
                    final_snapshot(args, mysql)
                elif args.action == "handoff":
                    handoff(args, mysql)
                else:
                    resume(args, mysql, record)
    except (OSError, ValueError, KeyError, subprocess.SubprocessError) as failure:
        message = str(failure) if isinstance(failure, ValueError) else type(failure).__name__
        parser.exit(1, f"V1 窗口操作受阻 · {message}\n")


if __name__ == "__main__":
    main()
