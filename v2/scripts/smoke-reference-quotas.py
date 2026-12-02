"""Check shared reference quotas through two real gateways and a loopback upstream."""

import argparse
import os
import secrets
import socket
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from runpy import run_path
from tempfile import TemporaryDirectory
from urllib.error import HTTPError
from urllib.request import ProxyHandler, Request, build_opener


class Upstream(BaseHTTPRequestHandler):
    def reply(self):
        self.rfile.read(int(self.headers.get("Content-Length", 0)))
        if any(self.headers.get(header) for header in ("X-User", "X-Tenant", "X-Workspace")):
            self.send_error(400)
            return
        self.send_response(204)
        self.end_headers()

    do_GET = do_POST = do_PUT = reply

    def log_message(self, *args):
        pass


def check(ports, origin, key, signed_token):
    client = build_opener(ProxyHandler({}))
    scopes = "catalog.read knowledge.membership.read knowledge.search.read knowledge.assistant.context " \
             "assistant.explain assistant.history.write knowledge.assistant.history"
    reader = signed_token(key, origin, scopes, subject="reader-a")
    second = signed_token(key, origin, scopes, subject="reader-b")
    insufficient = signed_token(key, origin, "knowledge.search.read", subject="reader-a")

    def call(port, method, path, token):
        request = Request(f"http://127.0.0.1:{port}{path}", method=method, headers={
            "Authorization": "Bearer " + token, "X-Tenant": "spoofed", "X-Workspace": "spoofed", "X-User": "spoofed"})
        try:
            with client.open(request, timeout=10) as response:
                return response.status
        except HTTPError as error:
            with error:
                return error.code

    first, other = ports
    search = "/api/v2/search/reference/releases/81/knowledge?q=PLM"
    module = "/api/v2/search/reference/releases/81/modules?q=PLM"
    helper = "/api/v2/assistant/reference/graph-explanations"
    stream = "/api/v2/assistant/reference/releases/81/answers/stream"
    turn = "/api/v2/assistant/reference/sessions/test/turns/1"
    statuses = [call(first, "GET", search, insufficient), call(first, "GET", search, reader),
                call(other, "GET", search, reader), call(first, "GET", search, reader),
                call(other, "GET", search, second), call(other, "GET", module, reader),
                call(first, "POST", helper, reader), call(other, "POST", stream, reader),
                call(first, "PUT", turn, reader), call(other, "PUT", turn, second)]
    assert statuses == [403, 204, 204, 429, 204, 204, 204, 204, 429, 204], statuses
    print("PASS 双网关共享主体预算，隔离全文和模型配额，耗尽返回 429，跨入口与伪造身份头无法绕过", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--logs", type=Path, required=True)
    args = parser.parse_args()
    redis = os.environ.get("BIZATLAS_V2_REDIS_URL")
    if not redis:
        parser.error("需要配置测试 Redis 的 BIZATLAS_V2_REDIS_URL")
    args.logs.mkdir(parents=True, exist_ok=True)
    harness = run_path(str(Path(__file__).with_name("smoke-foundation.py")))
    with socket.socket() as left, socket.socket() as right:
        for reserve in (left, right):
            reserve.bind(("127.0.0.1", 0))
        ports = (left.getsockname()[1], right.getsockname()[1])
    gateways = []
    with TemporaryDirectory() as directory, ThreadingHTTPServer(("127.0.0.1", 0), Upstream) as upstream:
        threading.Thread(target=upstream.serve_forever, daemon=True).start()
        key = Path(directory) / "issuer.pem"
        issuer, origin = harness["start_issuer"](key, [])
        address = f"http://127.0.0.1:{upstream.server_port}"
        env = dict(os.environ, SPRING_PROFILES_ACTIVE="local-static", BIZATLAS_V2_BIND_ADDRESS="127.0.0.1",
                   BIZATLAS_V2_ISSUER=origin, BIZATLAS_V2_REFERENCE_ROUTES_ENABLED="true", BIZATLAS_V2_ASSISTANT_ROUTE_ENABLED="true",
                   BIZATLAS_V2_SEARCH_ORIGIN=address, BIZATLAS_V2_ASSISTANT_ORIGIN=address,
                   BIZATLAS_V2_RATE_LIMIT_REDIS_ENABLED="true", BIZATLAS_V2_RATE_LIMIT_REDIS_URL=redis,
                   BIZATLAS_V2_RATE_LIMIT_NAMESPACE="fixture-" + secrets.token_hex(8),
                   BIZATLAS_V2_FULLTEXT_RATE_BURST="2", BIZATLAS_V2_FULLTEXT_RATE_REFILL="1", BIZATLAS_V2_FULLTEXT_RATE_PERIOD="1m",
                   BIZATLAS_V2_MODEL_REQUEST_RATE_BURST="2", BIZATLAS_V2_MODEL_REQUEST_RATE_REFILL="1",
                   BIZATLAS_V2_MODEL_REQUEST_RATE_PERIOD="1m")
        try:
            for port in ports:
                gateway = harness["start_service"]("gateway", "bizatlas-gateway",
                                                   env | {"BIZATLAS_V2_GATEWAY_PORT": str(port)}, args.logs, f"-{port}")
                gateways.append(gateway)
                harness["wait_ready"](gateway, port)
            check(ports, origin, key, harness["signed_token"])
        finally:
            harness["stop"](*gateways)
            issuer.shutdown()
            issuer.server_close()
            upstream.shutdown()


if __name__ == "__main__":
    main()
