"""隔离实验。参数为已冻结的 3.5.0 建表 SQL、全新私有输出目录。不接受外部数据库或服务名。"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import secrets
import subprocess
import time

VENDOR = "sha256:194e423ec1c0a892f8346355f5b4ec9a471380e5a6eb2182ee135e82f1dfca05"
NATIVE = "eclipse-temurin@sha256:4faa9eaf440514dd4f7ef71fecb92526e13679aea039bed5d2fc98e885c60dee"
MYSQL = "mysql@sha256:85b9bf2e29cf836ecb8c2a15a935d4ba0c606631dff1dd79531a11983c638f2a"
SQL_SHA = "0ab12dbda74de586dd71a044f52136ae17ebfcde82ee8e5693a689a34f56b600"
APP_SHA = "45d1817380aade010d4ef0a3dec5b1ef3d93e27722a0a2c55b76ea56fb4826f9"
JAVA = ("-Xmx256m -Xss512k -XX:ReservedCodeCacheSize=64m -XX:MaxDirectMemorySize=64m "
        "-XX:+UseSerialGC -XX:ActiveProcessorCount=1 -XX:NativeMemoryTracking=summary -javaagent:/meter.jar")


def docker(*args, stdin=None, env=None):
    return subprocess.run(["docker", *args], input=stdin, env=env, check=True, timeout=60,
                          stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True).stdout.strip()


def wait_for(test, timeout=90):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        try:
            if test():
                return
        except subprocess.CalledProcessError:
            pass
        time.sleep(2)
    raise TimeoutError("隔离环境未在预算内恢复")


def checked(file, digest):
    data = file.read_bytes()
    if hashlib.sha256(data).hexdigest() != digest:
        raise ValueError("冻结输入摘要不符")
    return data


def bootstrap(path, token):
    schema, marker, _ = checked(path, SQL_SHA).decode().partition("-- ================== for default data")
    if not marker:
        raise ValueError("未找到初始化边界")
    tables = "\n".join(s for s in schema.splitlines() if not s.startswith(("CREATE DATABASE", "USE ")))
    # 每个架构一个临时库，用 2s/3s 加速调度，拒绝导入默认管理员或供应商作业。
    for arch in ("amd64", "arm64"):
        yield f"""CREATE DATABASE {arch}; USE {arch};
{tables}
INSERT INTO xxl_job_lock(lock_name) VALUES ('schedule_lock');
INSERT INTO xxl_job_group(app_name,name,address_type,address_list,access_token,update_time)
VALUES ('p0','P0',1,'http://127.0.0.1:3333/','{token}',NOW());"""
        for period in (2, 3):
            yield f"""INSERT INTO xxl_job_info(job_group,name,author,schedule_type,schedule_conf,misfire_strategy,
executor_route_strategy,executor_handler,executor_param,executor_block_strategy,executor_timeout,
executor_fail_retry_count,glue_type,glue_source,glue_updatetime,trigger_status,add_time,update_time,trigger_next_time)
VALUES (1,'test{period}','P0','FIX_RATE','{period}','DO_NOTHING','FIRST','test{period}','','DISCARD_LATER',
30,0,'BEAN','',NOW(),1,NOW(),NOW(),1000*unix_timestamp()+10000);"""


def memory(admin):
    # 命令只在实验容器内运行，输出不包含环境、SQL 连接信息和回调内容。
    lines = docker("exec", admin, "sh", "-c",
                   'cd /sys/fs/cgroup; cat memory.current memory.peak memory.stat cpu.stat; '
                   'cd /proc/$(cat /tmp/java.pid) || exit 1; cat status smaps').splitlines()
    row = dict(cgroup=int(lines[0]) // 1024, peak=int(lines[1]) // 1024, rwx=0, high=0)
    for line in lines:
        if re.match(r"^(anon |file |kernel |usage_usec |VmRSS:|RssAnon:|Threads:)", line):
            key, value, *_ = line.split()
            row[key.rstrip(":")] = int(value) // (1024 if key in ("anon", "file", "kernel") else 1)
        elif re.match("^[0-9a-f]+-", line):
            address, mode, *_ = line.split()
            start = int(address.split("-")[0], 16)
        elif line.startswith("Rss:"):
            if mode == "rwxp":
                row["rwx"] += int(line.split()[1])
            if start >= 2 ** 47:
                row["high"] += int(line.split()[1])
    logs = docker("logs", "--tail", "250", admin)
    meter = re.findall("^METER .+", logs, re.M)
    if meter:
        row.update({k: int(v) for k, v in re.findall(r"(\w+)=(\d+)", meter[-1])})
        row["jvmMs"] = int(meter[-1].split()[1])
    nmt = re.findall("^NMT .+", logs, re.M)
    if nmt:
        for k, v in re.findall(r"(Total:|- [\w ]+ \() *reserved=\d+KB, committed=(\d+)KB", nmt[-1]):
            row["nmt_" + k.strip("- (:")] = int(v)
    return row


def lab(schema, out, recovery_only):
    os.umask(0o077)
    out.mkdir(mode=0o700, parents=True, exist_ok=False)
    subprocess.run(["javac", "--release", "17", "-d", out, Path(__file__).with_name("Meter.java")], check=True)
    (out / "manifest").write_text("Premain-Class: Meter\n")
    subprocess.run(["jar", "cfm", "meter.jar", "manifest", "Meter.class", "Meter$1.class"], cwd=out, check=True)
    network = "p0-memory-" + secrets.token_hex(8)
    password, token = secrets.token_hex(24), secrets.token_hex(24)
    containers = []

    def create(*args, **env):
        cid = docker("create", "--pull", "never", "--network", network, *args, env={**os.environ, **env})
        cid = cid.splitlines()[-1]
        if not re.fullmatch("[a-f0-9]{64}", cid):
            raise ValueError("未取得隔离实例 ID")
        containers.append(cid)
        return cid

    def sql(statement):
        return docker("exec", "-i", db, "sh", "-c", 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -NB',
                      stdin=statement)

    def receipt(stage, **fields):
        with (out / "receipt.jsonl").open("a") as stream:
            print(json.dumps(dict(time=int(time.time()), stage=stage, **fields)), file=stream)

    def results(arch):
        return sql(f"SELECT job_id,trigger_code,handle_code,count(*),max(id),max(trigger_time) "
                   f"FROM {arch}.xxl_job_log GROUP BY 1,2,3")

    def threshold():
        return int(sql("SELECT coalesce(max(id),0) FROM arm64.xxl_job_log"))

    def recovered(stage, after):
        wait_for(lambda: sql("SELECT count(DISTINCT job_id) FROM arm64.xxl_job_log "
                             f"WHERE id>{after} AND trigger_code=200 AND handle_code=200") == "2")
        http = docker("exec", arm, "curl", "--max-time", "10", "-sf", "-o", "/dev/null", "-w", "%{http_code}",
                      "http://127.0.0.1:8080/auth/login")
        receipt(stage, after=after, http=http, results=results("arm64"),
                restarts=docker("inspect", "-f", "{{.RestartCount}}", arm))
        if http != "200":
            raise ValueError("管理端未就绪")

    docker("network", "create", "--internal", network)
    try:
        db = create("--network-alias", "mysql", "--memory=400m", "--cpus=.5", "-e", "MYSQL_ROOT_PASSWORD",
                    "-e", "MYSQL_ROOT_HOST=%", MYSQL, "--innodb-buffer-pool-size=32M",
                    "--innodb-redo-log-capacity=16M", "--performance-schema=OFF", "--key-buffer-size=1M",
                    "--skip-log-bin", "--max-connections=50", MYSQL_ROOT_PASSWORD=password)
        docker("start", db)
        wait_for(lambda: sql("SELECT @@port") == "3306")
        sql("\n".join(bootstrap(schema, token)))
        admins = {}
        for arch, image, limit in [("amd64", VENDOR, "896m"), ("arm64", NATIVE, "660m")]:
            cid = create("--platform", "linux/" + arch, "--memory", limit, "--cpus=.75", "--restart=on-failure:3",
                         "-e", "LAB_NAME=p0", "-e", "JAVA_TOOL_OPTIONS=" + JAVA, "-e", "SPRING_DATASOURCE_USERNAME=root",
                         "-e", "SPRING_DATASOURCE_PASSWORD", "-e", "XXL_JOB_ACCESSTOKEN",
                         "-e", "SPRING_DATASOURCE_URL=jdbc:mysql://mysql:3306/" + arch +
                         "?connectionTimeZone=UTC&allowPublicKeyRetrieval=true",
                         "-e", "LOGGING_LEVEL_COM_XXL_JOB_ADMIN_BUSINESS_SERVICE_THREAD=WARN",
                         "--entrypoint", "sh", image, "-c", "java -jar /app.jar & echo $! >/tmp/java.pid; wait $!",
                         SPRING_DATASOURCE_PASSWORD=password, XXL_JOB_ACCESSTOKEN=token)
            if arch == "amd64":
                docker("cp", cid + ":/app.jar", str(out / "app.jar"))
                checked(out / "app.jar", APP_SHA)
            else:
                docker("cp", str(out / "app.jar"), cid + ":/app.jar")
            docker("cp", str(out / "meter.jar"), cid + ":/meter.jar")
            admins[arch] = cid
        if recovery_only:
            # 同一官方 jar 仍从验证过的 AMD64 容器提取，但跳过模拟运行。
            admins.pop("amd64")
        minimum = 8 if recovery_only else 100
        for cid in admins.values():
            docker("start", cid)
        for _ in range(50):
            ready = True
            for arch, cid in admins.items():
                values = memory(cid)
                receipt("sample", arch=arch, results=results(arch), **values)
                ready &= "nmt_Total" in values and int(sql(f"SELECT count(*) FROM {arch}.xxl_job_log "
                                                          "WHERE trigger_code=200 AND handle_code=200")) >= minimum
            if ready:
                break
            time.sleep(10)
        else:
            raise TimeoutError("调度成功不足或缺少 NMT")
        arm = admins["arm64"]
        if "amd64" in admins:
            docker("stop", admins["amd64"])
        # 保留同一隔离数据库。先等到 Admin 真异常退出并被 Docker 拉起，再按新的日志水位验收。
        previous = docker("inspect", "-f", "{{.RestartCount}}", arm)
        docker("exec", arm, "sh", "-c", 'kill -9 "$(cat /tmp/java.pid)"')
        wait_for(lambda: docker("inspect", "-f", "{{.RestartCount}}", arm) != previous)
        recovered("crash", threshold())
        docker("restart", arm)
        recovered("restart", threshold())
        docker("stop", db)
        receipt("db-offline", running=docker("inspect", "-f", "{{.State.Running}}", db))
        time.sleep(20)
        docker("start", db)
        wait_for(lambda: sql("SELECT @@port") == "3306")
        receipt("db-online", errors=docker("logs", "--since", "45s", arm).count("CommunicationsException"))
        recovered("reconnect", threshold())
    finally:
        for cid in reversed(containers):
            docker("rm", "-fv", cid)
        docker("network", "rm", network)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("schema", type=Path)
    parser.add_argument("out", type=Path)
    parser.add_argument("--recovery-only", action="store_true", help="只做 ARM64 调度和恢复演练")
    args = parser.parse_args()
    lab(args.schema, args.out, args.recovery_only)
