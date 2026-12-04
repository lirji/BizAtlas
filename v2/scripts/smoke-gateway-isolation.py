"""Exercise slow-call isolation and circuit recovery in a real loopback Gateway."""

import argparse
import hashlib
import json
import os
import socket
import subprocess
import threading
import time
from concurrent.futures import ThreadPoolExecutor
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from runpy import run_path
from tempfile import TemporaryDirectory
from urllib.error import HTTPError
from urllib.request import ProxyHandler, Request, build_opener


CATALOG = "/api/v2/catalog/releases/81/modules/module.manufacturing.plm-change"
GRAPH = "/api/v2/graph/reference/releases/81/path"
CATALOG_FALLBACK = "/internal/catalog-unavailable"
SLOW_REQUESTS = 6
TIMEOUT_MS = 1200
OPEN_WINDOW_SECONDS = 5
CALL_TIMEOUT_SECONDS = 8


class Fixture(BaseHTTPRequestHandler):
    def do_GET(self):
        self.server.record(self.path)
        if not self.headers.get("Authorization", "").startswith("Bearer ") or any(
            self.headers.get(header) is not None for header in ("X-User", "X-Tenant", "X-Workspace")
        ):
            self.send_error(400)
            return
        if self.path == CATALOG and not self.server.catalog_ready.wait(CALL_TIMEOUT_SECONDS):
            return
        if self.path not in (CATALOG, GRAPH):
            self.send_error(404)
            return
        try:
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.end_headers()
            self.wfile.write(json.dumps({"route": self.path}).encode())
        except (BrokenPipeError, ConnectionResetError):
            # Gateway 已按预算取消慢请求，测试服务仅结束该连接。
            pass

    def log_message(self, *args):
        pass


class FixtureServer(ThreadingHTTPServer):
    def __init__(self):
        super().__init__(("127.0.0.1", 0), Fixture)
        self.catalog_ready = threading.Event()
        self.changed = threading.Condition()
        self.counts = {}
        self.catalog_ready.set()

    @property
    def origin(self):
        return f"http://127.0.0.1:{self.server_port}"

    def record(self, path):
        with self.changed:
            self.counts[path] = self.counts.get(path, 0) + 1
            self.changed.notify_all()

    def count(self, path):
        with self.changed:
            return self.counts.get(path, 0)

    def wait_for(self, path, count):
        with self.changed:
            return self.changed.wait_for(lambda: self.counts.get(path, 0) >= count, timeout=TIMEOUT_MS / 1000)


def read(port, path, token=None):
    headers = {"X-Tenant": "untrusted", "X-Workspace": "untrusted", "X-User": "untrusted"}
    if token:
        headers["Authorization"] = "Bearer " + token
    opener = build_opener(ProxyHandler({}))
    start = time.monotonic()
    request = Request(f"http://127.0.0.1:{port}{path}", headers=headers)
    try:
        response = opener.open(request, timeout=CALL_TIMEOUT_SECONDS)
    except HTTPError as error:
        response = error
    with response:
        payload = json.load(response) if response.headers.get_content_type() == "application/json" else None
        return response.code, payload, round((time.monotonic() - start) * 1000, 1)


def expect(reply, code, payload=None):
    if reply[0] != code or payload is not None and reply[1] != payload:
        raise AssertionError((code, payload, reply))
    return reply[2]


def verify(port, fixture, reader, graph_only):
    expect(read(port, CATALOG), 401)
    expect(read(port, CATALOG, graph_only), 403)
    expect(read(port, CATALOG_FALLBACK, reader), 403)
    if fixture.count(CATALOG) != 0:
        raise AssertionError("鉴权失败的请求进入了目录上游")
    expect(read(port, CATALOG, reader), 200, {"route": CATALOG})
    expect(read(port, GRAPH, reader), 200, {"route": GRAPH})

    fallback = {"code": "CATALOG_UNAVAILABLE"}
    before = fixture.count(CATALOG)
    fixture.catalog_ready.clear()
    try:
        with ThreadPoolExecutor(SLOW_REQUESTS) as pool:
            calls = [pool.submit(read, port, CATALOG, reader) for _ in range(SLOW_REQUESTS)]
            if not fixture.wait_for(CATALOG, before + 1):
                raise AssertionError("目录慢请求未进入受控上游")
            graph_ms = expect(read(port, GRAPH, reader), 200, {"route": GRAPH})
            if graph_ms >= TIMEOUT_MS or all(call.done() for call in calls):
                raise AssertionError(f"未能在目录请求仍在途时完成图谱调用: {graph_ms} ms")
            slow_ms = [expect(call.result(), 503, fallback) for call in calls]
            if any(not TIMEOUT_MS * 0.75 <= elapsed < 2 * TIMEOUT_MS for elapsed in slow_ms):
                raise AssertionError(f"目录降级未遵循配置超时: {slow_ms}")
        upstream_before_reject = fixture.count(CATALOG)
        if upstream_before_reject - before != SLOW_REQUESTS:
            raise AssertionError("慢请求转发次数与样本数不符")
        fast_ms = expect(read(port, CATALOG, reader), 503, fallback)
        if fast_ms >= TIMEOUT_MS or fixture.count(CATALOG) != upstream_before_reject:
            raise AssertionError("熔断开启后未按预算快拒，或仍然调用目录上游")
        expect(read(port, GRAPH, reader), 200, {"route": GRAPH})
    finally:
        fixture.catalog_ready.set()

    recovery_start = time.monotonic()
    while time.monotonic() - recovery_start < OPEN_WINDOW_SECONDS + 3:
        result = read(port, CATALOG, reader)
        if result[0] == 200:
            expect(result, 200, {"route": CATALOG})
            expect(read(port, CATALOG, reader), 200, {"route": CATALOG})
            return {"slowRequests": SLOW_REQUESTS, "catalogTimeoutMs": TIMEOUT_MS,
                    "timeoutsMs": slow_ms, "healthyGraphMs": graph_ms,
                    "openBreakerMs": fast_ms, "recoveryMs": round((time.monotonic() - recovery_start) * 1000, 1)}
        expect(result, 503, fallback)
        time.sleep(0.2)
    raise AssertionError("恢复目录后未能在半开回探窗口重新读取目录")


def run(jar, logs):
    harness = run_path(str(Path(__file__).with_name("smoke-foundation.py")))
    with socket.socket() as reserved:
        reserved.bind(("127.0.0.1", 0))
        port = reserved.getsockname()[1]
    with TemporaryDirectory() as temporary, FixtureServer() as fixture:
        threading.Thread(target=fixture.serve_forever, daemon=True).start()
        issuer, issuer_origin = harness["start_issuer"](Path(temporary) / "issuer.pem", [])
        reader = harness["signed_token"](Path(temporary) / "issuer.pem", issuer_origin,
                                         "catalog.read knowledge.membership.read")
        graph_only = harness["signed_token"](Path(temporary) / "issuer.pem", issuer_origin, "knowledge.membership.read")
        retained = {key: os.environ[key] for key in ("PATH", "LANG", "LC_ALL", "TMPDIR") if key in os.environ}
        environment = dict(retained, SPRING_PROFILES_ACTIVE="local-static",
                           BIZATLAS_V2_BIND_ADDRESS="127.0.0.1", BIZATLAS_V2_GATEWAY_PORT=str(port),
                           BIZATLAS_V2_ISSUER=issuer_origin, BIZATLAS_V2_CATALOG_ORIGIN=fixture.origin,
                           BIZATLAS_V2_GRAPH_ORIGIN=fixture.origin, BIZATLAS_V2_REFERENCE_ROUTES_ENABLED="true",
                           BIZATLAS_V2_RATE_LIMIT_REDIS_ENABLED="false", BIZATLAS_V2_WEB_READING_ENABLED="false",
                           BIZATLAS_V2_WEB_GOVERNANCE_ENABLED="false", BIZATLAS_V2_WEB_ACCOUNT_ENABLED="false",
                           BIZATLAS_V2_WEB_PLANNING_ENABLED="false", BIZATLAS_V2_ASSISTANT_ROUTE_ENABLED="false",
                           BIZATLAS_V2_TRACE_EXPORT_ENABLED="false", BIZATLAS_V2_METRICS_EXPORT_ENABLED="false",
                           BIZATLAS_V2_CATALOG_ROUTE_TIMEOUT=f"{TIMEOUT_MS}ms",
                           JAVA_TOOL_OPTIONS="-Xms32m -Xmx192m -XX:ActiveProcessorCount=1")
        with (logs / "gateway.log").open("wb") as log:
            gateway = subprocess.Popen([harness["JAVA"], "-jar", str(jar.resolve())], env=environment,
                                       stdout=log, stderr=subprocess.STDOUT)
        try:
            harness["wait_ready"](gateway, port)
            return verify(port, fixture, reader, graph_only)
        finally:
            fixture.catalog_ready.set()
            harness["stop"](gateway)
            issuer.shutdown()
            issuer.server_close()
            fixture.shutdown()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--logs", type=Path, required=True, help="新的回执目录，保留上次故障证据")
    default = Path(__file__).resolve().parents[1] / "gateway/target/bizatlas-gateway-2.0.0-SNAPSHOT.jar"
    parser.add_argument("--gateway-jar", type=Path, default=default)
    args = parser.parse_args()
    if not args.gateway_jar.is_file():
        parser.error("需要已经构建的 V2 网关 JAR")
    if args.logs.exists():
        parser.error("回执目录已存在")
    digest = hashlib.sha256()
    with args.gateway_jar.open("rb") as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(chunk)
    args.logs.mkdir(mode=0o700, parents=True)
    receipt = run(args.gateway_jar, args.logs) | {"gatewaySha256": digest.hexdigest()}
    rendered = json.dumps(receipt, ensure_ascii=False, indent=2) + "\n"
    (args.logs / "receipt.json").write_text(rendered, encoding="utf-8")
    print(rendered, end="")


if __name__ == "__main__":
    main()
