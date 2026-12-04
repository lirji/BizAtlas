"""Verify hot application of the Gateway catalog budget against an isolated Nacos process."""

import argparse
import base64
import hashlib
import json
import os
import secrets
import shutil
import socket
import subprocess
import threading
import time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from runpy import run_path
from tempfile import TemporaryDirectory
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode
from urllib.request import ProxyHandler, Request, build_opener


CATALOG = "/api/v2/catalog/releases/81/modules/module.manufacturing.plm-change"
DATA_ID = "bizatlas-v2-gateway-catalog-budget.properties"
GROUP = "BIZATLAS_V2"
KEY = "bizatlas.gateway.catalog-read-response-timeout-ms"
FALLBACK = {"code": "CATALOG_UNAVAILABLE"}
SHORT = 500
INITIAL = 4500
RECOVERED = 2000
ACTIVATED = "目录响应预算生效，{} 毫秒"
REJECTED = "目录响应预算配置未通过校验"
EMPTY = "目录响应预算配置为空"
LOGIN = "/nacos/v3/auth/user/login"
CONFIG = "/nacos/v3/admin/cs/config"


def ports():
    attempts = 24
    for _ in range(attempts):
        server = 20000 + secrets.randbelow(15000)
        with socket.socket() as a, socket.socket() as b, socket.socket() as c:
            try:
                for sock, port in ((a, server), (b, server + 1000), (c, server + 1001)):
                    sock.bind(("127.0.0.1", port))
                return server
            except OSError:
                pass
    raise RuntimeError("无法取得隔离 Nacos 端口")


def any_port():
    with socket.socket() as reserved:
        reserved.bind(("127.0.0.1", 0))
        return reserved.getsockname()[1]


def eventually(predicate, failure, seconds=30):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        if predicate():
            return
        time.sleep(0.1)
    raise AssertionError(failure)


class ConfigPlane:
    def __init__(self, java, distro, home, logs):
        self.java = java
        self.distro = distro
        self.home = home
        self.logs = logs
        self.port = ports()
        self.console = any_port()
        self.username = "nacos"
        self.password = secrets.token_hex(18)
        self.namespace = "bizatlas-budget-" + secrets.token_hex(8)
        self.revisions = {}
        self.token = None
        self.process = None
        self.opener = build_opener(ProxyHandler({}))
        (home / "conf").mkdir(parents=True)
        shutil.copyfile(distro / "conf/nacos-logback.xml", home / "conf/nacos-logback.xml")
        settings = (distro / "conf/application.properties").read_text(encoding="utf-8")
        private = {
            "nacos.server.main.port": self.port,
            "nacos.console.port": self.console,
            "server.address": "127.0.0.1",
            "nacos.inetutils.ip-address": "127.0.0.1",
            "nacos.core.auth.system.type": "nacos",
            "nacos.core.auth.enabled": "true",
            "nacos.core.auth.admin.enabled": "true",
            "nacos.core.auth.console.enabled": "true",
            "nacos.core.auth.server.identity.key": "isolated-budget",
            "nacos.core.auth.server.identity.value": secrets.token_hex(20),
            "nacos.core.auth.plugin.nacos.token.secret.key": base64.b64encode(secrets.token_bytes(40)).decode(),
        }
        self.bootstrap = home / "bootstrap.args"
        self.bootstrap.write_text(
            "\n".join(f"-D{key}={value}" for key, value in private.items() if key.startswith("nacos.")) + "\n",
            encoding="utf-8")
        (home / "conf/application.properties").write_text(
            settings + "\n" + "\n".join(f"{key}={value}" for key, value in private.items()) + "\n",
            encoding="utf-8")

    @property
    def address(self):
        return f"127.0.0.1:{self.port}"

    def api(self, path, fields, method="POST"):
        encoded = urlencode(fields)
        kwargs = {"headers": {"accessToken": self.token} if self.token else {}, "method": method}
        if method in ("GET", "DELETE"):
            path += "?" + encoded
        else:
            kwargs["data"] = encoded.encode()
        request = Request(f"http://{self.address}{path}", **kwargs)
        with self.opener.open(request, timeout=3) as response:
            return json.load(response)

    def start(self, stage, initialize=False):
        log_path = self.logs / f"nacos-{stage}.log"
        with log_path.open("wb") as output:
            self.process = subprocess.Popen([
                self.java, "-Xms128m", "-Xmx384m", "-XX:ActiveProcessorCount=1",
                "-Dnacos.standalone=true", "-Dnacos.remote.grpc.listen.ip=127.0.0.1",
                f"-Dnacos.home={self.home}", f"-Duser.home={self.home}", f"@{self.bootstrap}",
                f"-Dloader.path={self.distro / 'plugins'}", "-jar", str(self.distro / "target/nacos-server.jar"),
                f"--spring.config.location=file:{self.home / 'conf/application.properties'}",
                f"--logging.config={self.home / 'conf/nacos-logback.xml'}",
            ], cwd=self.home, env=retained(), stdout=output, stderr=subprocess.STDOUT)

        def login():
            if self.process.poll() is not None:
                raise RuntimeError("隔离 Nacos 提前退出")
            try:
                if initialize:
                    try:
                        self.api("/nacos/v3/auth/user/admin", {"password": self.password})
                    except HTTPError:
                        pass
                self.token = self.api(LOGIN, {"username": self.username, "password": self.password}).get("accessToken")
                return bool(self.token)
            except (URLError, TimeoutError):
                return False

        self.token = None
        eventually(login, "隔离 Nacos 控制面登录超时", seconds=65)
        if initialize:
            receipt = self.api("/nacos/v3/admin/core/namespace", {
                "namespaceId": self.namespace, "namespaceName": self.namespace, "namespaceDesc": "Gateway catalog budget",
            })
            assert receipt["code"] == 0

    def publish(self, stage, value, settings=None):
        content = settings if settings is not None else f"{KEY}={value}"
        fields = self.fields() | {"type": "properties", "content": content}
        receipt = self.api(CONFIG, fields)
        assert receipt["code"] == 0 and receipt["data"]
        latest = self.api(CONFIG, self.fields(), method="GET")
        config_md5 = hashlib.md5(content.encode(), usedforsecurity=False).hexdigest()
        assert latest["code"] == 0 and latest["data"]["md5"] == config_md5
        self.revisions[stage] = latest["data"]["md5"]

    def delete(self):
        receipt = self.api(CONFIG, self.fields(), method="DELETE")
        assert receipt["code"] == 0 and receipt["data"]

    def fields(self):
        return {"namespaceId": self.namespace, "groupName": GROUP, "dataId": DATA_ID}

    def stop(self, stop_process):
        stop_process(self.process)
        if self.process is not None:
            assert self.process.poll() is not None


def retained():
    return {key: os.environ[key] for key in ("PATH", "LANG", "LC_ALL", "TMPDIR") if key in os.environ}


def verify(port, key, disallowed, fixture, plane, logs, read, expect, stop_process):
    gateway_log = logs / "gateway.log"

    def log_count(marker):
        return gateway_log.read_text(encoding="utf-8").count(marker)

    def change(stage, value, marker, settings=None):
        previous = log_count(marker)
        plane.publish(stage, value, settings)
        eventually(lambda: log_count(marker) > previous, f"未观察到 {stage} 的确认日志")

    def slow():
        fixture.catalog_ready.clear()
        try:
            elapsed = expect(read(port, CATALOG, key), 503, FALLBACK)
            assert 350 <= elapsed < 1500, elapsed
            return elapsed
        finally:
            fixture.catalog_ready.set()

    def fast():
        return expect(read(port, CATALOG, key), 200, {"route": CATALOG})

    def delayed_success():
        fixture.catalog_ready.clear()
        timer = threading.Timer(0.85, fixture.catalog_ready.set)
        timer.start()
        try:
            return fast()
        finally:
            timer.cancel()
            fixture.catalog_ready.set()

    assert log_count(ACTIVATED.format(INITIAL)) == 1, "网关未应用初次读取"
    expect(read(port, CATALOG), 401)
    expect(read(port, CATALOG, disallowed), 403)
    expect(read(port, "/internal/catalog-unavailable", key), 403)
    assert fixture.count(CATALOG) == 0, "未获授权的调用进入了目录上游"
    first_ready = fast()
    fixture.catalog_ready.clear()
    with ThreadPoolExecutor(max_workers=1) as worker:
        try:
            before = fixture.count(CATALOG)
            pending = worker.submit(read, port, CATALOG, key)
            assert fixture.wait_for(CATALOG, before + 1), "旧预算请求未到达上游"
            change("hotUpdate", SHORT, ACTIVATED.format(SHORT))
            updated_ms = expect(read(port, CATALOG, key), 503, FALLBACK)
            assert 350 <= updated_ms < 1500, updated_ms
            assert not pending.done(), "正在处理的请求被新预算提前中断"
        finally:
            fixture.catalog_ready.set()
        in_flight_ms = expect(pending.result(), 200, {"route": CATALOG})
    fast()
    change("invalidValue", 0, REJECTED, settings=f"{KEY}=99")
    invalid_ms = slow()
    fast()
    change("foreignProperty", 0, REJECTED,
           settings=f"{KEY}={RECOVERED}\nspring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:9")
    foreign_ms = slow()
    fast()

    plane.stop(stop_process)
    offline_ms = slow()
    fast()
    plane.start("restart")
    change("reconnectUpdate", RECOVERED, ACTIVATED.format(RECOVERED))
    recovered_ms = delayed_success()
    assert recovered_ms >= SHORT, recovered_ms
    change("manualRollback", SHORT, ACTIVATED.format(SHORT))
    rollback_ms = slow()
    fast()
    before = log_count(EMPTY)
    plane.delete()
    eventually(lambda: log_count(EMPTY) > before, "删除配置未被原网关监听")
    deleted_ms = slow()
    fast()
    return {
        "namespace": plane.namespace, "baselineMs": INITIAL, "shortMs": SHORT, "recoveredBudgetMs": RECOVERED,
        "firstReadyMs": first_ready, "updatedMs": updated_ms, "inFlightOldBudgetMs": in_flight_ms,
        "invalidMs": invalid_ms, "foreignMs": foreign_ms, "offlineMs": offline_ms, "recoveredMs": recovered_ms,
        "rollbackMs": rollback_ms, "deletedMs": deleted_ms, "configMd5": plane.revisions,
        "gatewayStayedOnSameProcess": True,
    }


def run(gateway_jar, distro, logs):
    foundation = run_path(str(Path(__file__).with_name("smoke-foundation.py")))
    isolation = run_path(str(Path(__file__).with_name("smoke-gateway-isolation.py")))
    with TemporaryDirectory(dir=logs) as directory, isolation["FixtureServer"]() as fixture:
        temporary = Path(directory)
        plane = ConfigPlane(foundation["JAVA"], distro, temporary / "nacos", logs)
        issuer = gateway = None
        threading.Thread(target=fixture.serve_forever, daemon=True).start()
        try:
            plane.start("initial", initialize=True)
            plane.publish("startup", INITIAL)
            pem = temporary / "issuer.pem"
            issuer, issuer_origin = foundation["start_issuer"](pem, [])
            key = foundation["signed_token"](pem, issuer_origin, "catalog.read")
            disallowed = foundation["signed_token"](pem, issuer_origin, "knowledge.membership.read")
            port = any_port()
            environment = dict(retained(), SPRING_PROFILES_ACTIVE="nacos",
                               SPRING_APPLICATION_JSON=json.dumps({
                                   "spring.cloud.nacos.discovery.enabled": False,
                                   "spring.cloud.discovery.client.simple.instances.bizatlas-v2-catalog": [
                                       {"uri": fixture.origin}
                                   ],
                               }),
                               BIZATLAS_V2_NACOS_ADDRESS=plane.address, BIZATLAS_V2_NACOS_NAMESPACE=plane.namespace,
                               BIZATLAS_V2_NACOS_USER=plane.username, BIZATLAS_V2_NACOS_PASSWORD=plane.password,
                               BIZATLAS_V2_BIND_ADDRESS="127.0.0.1", BIZATLAS_V2_GATEWAY_PORT=str(port),
                               BIZATLAS_V2_ISSUER=issuer_origin,
                               JAVA_TOOL_OPTIONS="-Xms32m -Xmx192m -XX:ActiveProcessorCount=1")
            with (logs / "gateway.log").open("wb") as output:
                gateway = subprocess.Popen([foundation["JAVA"], f"-Duser.home={temporary}", "-jar", str(gateway_jar)], env=environment,
                                           cwd=temporary, stdout=output, stderr=subprocess.STDOUT)
            foundation["wait_ready"](gateway, port)
            result = verify(port, key, disallowed, fixture, plane, logs, isolation["read"], isolation["expect"],
                            foundation["stop"])
            assert gateway.poll() is None
            return result
        finally:
            fixture.catalog_ready.set()
            foundation["stop"](gateway, plane.process)
            if issuer is not None:
                issuer.shutdown()
                issuer.server_close()
            fixture.shutdown()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--nacos-dist", type=Path, required=True, help="已解包的 Nacos 3.1.1 发行目录")
    parser.add_argument("--gateway-jar", type=Path, required=True, help="当前 BizAtlas Gateway 可执行 JAR")
    parser.add_argument("--logs", type=Path, required=True, help="新的回执目录")
    args = parser.parse_args()
    os.umask(0o077)
    if not (args.nacos_dist / "target/nacos-server.jar").is_file() or not args.gateway_jar.is_file():
        parser.error("Nacos 发行或 Gateway JAR 不存在")
    args.logs.mkdir(mode=0o700, parents=True)
    gateway_digest = hashlib.sha256()
    with args.gateway_jar.open("rb") as binary:
        for chunk in iter(lambda: binary.read(1024 * 1024), b""):
            gateway_digest.update(chunk)
    receipt = run(args.gateway_jar.resolve(), args.nacos_dist.resolve(), args.logs.resolve())
    receipt["gatewaySha256"] = gateway_digest.hexdigest()
    output = json.dumps(receipt, ensure_ascii=False, indent=2) + "\n"
    (args.logs / "receipt.json").write_text(output, encoding="utf-8")
    print(output, end="")


if __name__ == "__main__":
    main()
