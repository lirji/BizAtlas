"""Exercise the real Gateway and catalog against MySQL with an ephemeral OIDC test issuer."""

import argparse
import base64
import json
import math
import os
import secrets
import socket
import subprocess
import sys
import threading
import time
from concurrent.futures import ThreadPoolExecutor
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from tempfile import TemporaryDirectory
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode
from urllib.request import Request, urlopen

ROOT = Path(__file__).resolve().parents[2]
JAVA = str(Path(os.environ["JAVA_HOME"]) / "bin/java") if "JAVA_HOME" in os.environ else "java"
MODULE = "module.manufacturing.plm-change"
GATEWAY_PORT, CATALOG_PORT = 18811, 18812
SEARCH_PORT = int(os.environ.get("BIZATLAS_V2_SMOKE_SEARCH_PORT", "18813"))


def b64(data):
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode("ascii")


def signed_token(private_key, issuer, scope="", aud="bizatlas-v2", subject="fixture-reader"):
    header = {"alg": "RS256", "kid": "fixture-catalog"}
    claims = {"iss": issuer, "sub": subject, "aud": aud, "scope": scope,
              "exp": int(time.time()) + 180}
    message = ".".join(b64(json.dumps(part, separators=(",", ":")).encode()) for part in (header, claims))
    signature = subprocess.run(["openssl", "dgst", "-sha256", "-sign", str(private_key)],
                               input=message.encode(), capture_output=True, check=True).stdout
    return message + "." + b64(signature)


def start_issuer(private_key, traces):
    subprocess.run(["openssl", "genpkey", "-algorithm", "RSA", "-pkeyopt", "rsa_keygen_bits:2048", "-out",
                    str(private_key)], capture_output=True, check=True)
    raw = subprocess.check_output(["openssl", "rsa", "-in", str(private_key), "-modulus", "-noout"], text=True)
    modulus = b64(bytes.fromhex(raw.strip().split("=", 1)[1]))
    key = {"kty": "RSA", "n": modulus, "e": "AQAB", "kid": "fixture-catalog", "use": "sig", "alg": "RS256"}

    class Issuer(BaseHTTPRequestHandler):
        def do_GET(self):
            if self.path == "/.well-known/openid-configuration":
                content = {"issuer": origin, "jwks_uri": origin + "/jwks", "id_token_signing_alg_values_supported": ["RS256"],
                           "authorization_endpoint": origin + "/authorize"}
            elif self.path == "/jwks":
                content = {"keys": [key]}
            else:
                self.send_error(404)
                return
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.end_headers()
            self.wfile.write(json.dumps(content).encode())

        def do_POST(self):
            if self.path != "/v1/traces":
                self.send_error(404)
                return
            payload = self.rfile.read(int(self.headers["Content-Length"]))
            traces.append(payload)
            self.send_response(200)
            self.send_header("Content-Type", "application/x-protobuf")
            self.end_headers()

        def log_message(self, *args):
            pass

    server = ThreadingHTTPServer(("127.0.0.1", 0), Issuer)
    origin = f"http://127.0.0.1:{server.server_port}"
    threading.Thread(target=server.serve_forever, daemon=True).start()
    return server, origin


def wire_fields(data):
    """Read the wire types used by OTLP to test trace topology without a collector dependency."""
    pos = 0

    def varint():
        nonlocal pos
        value, shift = 0, 0
        while True:
            byte = data[pos]
            pos += 1
            value |= (byte & 127) << shift
            if byte < 128:
                return value
            shift += 7

    while pos < len(data):
        tag = varint()
        kind = tag & 7
        if kind == 0:
            varint()
            continue
        length = varint() if kind == 2 else {1: 8, 5: 4}[kind]
        if kind == 2:
            yield tag >> 3, data[pos:pos + length]
        pos += length


def fields(data, key):
    return [value for field, value in wire_fields(data) if field == key]


def check_trace(payloads, trace_id):
    by_service = {}
    for payload in payloads[:]:
        for resource_spans in fields(payload, 1):
            service = next((name for name in (b"bizatlas-v2-catalog", b"bizatlas-v2-gateway")
                            if any(name in resource for resource in fields(resource_spans, 1))), None)
            if service is None:
                continue
            for scope in fields(resource_spans, 2):
                by_service.setdefault(service, []).extend(dict(wire_fields(span)) for span in fields(scope, 2))
    gateway_ids = {span[2] for span in by_service.get(b"bizatlas-v2-gateway", []) if span.get(1) == trace_id}
    return any(span.get(1) == trace_id and span.get(4) in gateway_ids
               for span in by_service.get(b"bizatlas-v2-catalog", []))


def request(port, path, token=None, headers=None):
    fields = dict(headers or {})
    if token:
        fields["Authorization"] = "Bearer " + token
    try:
        with urlopen(Request(f"http://127.0.0.1:{port}{path}", headers=fields), timeout=8) as response:
            return response.status, json.load(response)
    except HTTPError as error:
        with error:
            content = json.load(error) if error.headers.get_content_type() == "application/json" else None
            return error.code, content


def wait_ready(process, port):
    deadline = time.monotonic() + 100
    while time.monotonic() < deadline:
        if process.poll() is not None:
            raise RuntimeError(f"服务 {port} 启动退出，详情见 smoke 日志")
        try:
            if request(port, "/actuator/health/readiness")[0] == 200:
                return
        except (URLError, TimeoutError):
            pass
        time.sleep(1)
    raise TimeoutError(f"服务 {port} readiness 超时")


def start_service(service, artifact, env, logs, stage=""):
    path = ROOT / "v2" / service / "target" / (artifact + "-2.0.0-SNAPSHOT.jar")
    with (logs / (service + stage + ".log")).open("wb") as log:
        return subprocess.Popen([JAVA, "-jar", str(path)], stdout=log, stderr=subprocess.STDOUT, env=env)


def stop(*services):
    for service in services:
        if service is not None and service.poll() is None:
            service.terminate()
            try:
                service.wait(25)
            except subprocess.TimeoutExpired:
                service.kill()
                service.wait(5)
                print("测试进程超过优雅停机窗口，已回收", flush=True)


def check(sequence, digest, origin, private_key):
    signed = signed_token(private_key, origin, "catalog.read")
    bad_signature = signed.rsplit(".", 1)[0] + ".aW52YWxpZA"
    wrong_aud = signed_token(private_key, origin, "catalog.read", aud="different-system")
    wrong_scope = signed_token(private_key, origin, "catalog.write")
    path = f"/api/v2/catalog/releases/{sequence}/modules/{MODULE}"
    expected = {"sequence": sequence, "sourceSha256": digest, "topic": "manufacturing", "moduleKey": MODULE}
    for port in (CATALOG_PORT, GATEWAY_PORT):
        assert request(port, path, headers={"X-Workspace": "reference", "X-User": "owner"})[0] == 401
        assert request(port, path, bad_signature)[0] == 401
        assert request(port, path, wrong_aud)[0] == 401
        assert request(port, path, wrong_scope)[0] == 403
        status, item = request(port, path, signed, {"X-Workspace": "other"})
        assert status == 200 and all(item[key] == expected[key] for key in expected) and item["title"]
        assert request(port, path + "-unknown", signed)[0] == 404
        assert request(port, f"/api/v2/catalog/releases/2147483647/modules/{MODULE}", signed)[0] == 404
        print(f"PASS {port} 令牌签名与受众、scope、精确目录、未知项", flush=True)
    return path, signed


def check_rate_limit(path, origin, private_key):
    token = signed_token(private_key, origin, "catalog.read", subject="fixture-burst")
    other_token = signed_token(private_key, origin, "catalog.read", subject="fixture-second-reader")
    with ThreadPoolExecutor(max_workers=6) as concurrent:
        codes = list(concurrent.map(lambda serial: request(GATEWAY_PORT, path, token, {"X-User": str(serial)})[0],
                                    range(16)))
    assert set(codes) == {200, 429}, codes
    assert request(GATEWAY_PORT, path, other_token)[0] == 200
    assert request(GATEWAY_PORT, "/internal/catalog-unavailable", other_token)[0] == 403
    deadline = time.monotonic() + 8
    while time.monotonic() < deadline:
        if request(GATEWAY_PORT, path, token)[0] == 200:
            print("PASS 单个验签主体触发 429、隔离其他主体、补充令牌后恢复", flush=True)
            return
        time.sleep(0.2)
    raise AssertionError("限流主体未恢复")


def check_cache_bursts(path, token, snapshot, log_path):
    """核对真实并发下的同键回源次数，以及 401 和未装载发行不会写入负缓存。"""
    module = next(item["key"] for item in snapshot["modules"] if item["key"] != MODULE)
    cold = path.rsplit("/", 1)[0] + "/" + module
    absent = path + "-cache-fixture"
    uninstalled = f"/api/v2/catalog/releases/2147483647/modules/{module}"

    def reads():
        return log_path.read_text().count("目录读取 MySQL 回源")

    for endpoint, status in ((cold, 200), (absent, 404)):
        before = reads()
        with ThreadPoolExecutor(max_workers=8) as pool:
            codes = list(pool.map(lambda _: request(CATALOG_PORT, endpoint, token)[0], range(16)))
        assert codes == [status] * 16, codes
        assert reads() - before == 1, endpoint
        assert request(CATALOG_PORT, endpoint)[0] == 401
        assert reads() - before == 1

    before = reads()
    for _ in range(2):
        assert request(CATALOG_PORT, uninstalled, token)[0] == 404
    assert reads() - before == 2
    print("PASS 16 请求同键冷读一次，固定发行缺失模块冷读一次，未装载发行不缓存", flush=True)


def check_reference_search(snapshot, seed_path, env, logs, origin, private_key, samples):
    search_env = dict(env, BIZATLAS_V2_SEARCH_SEED=str(seed_path.resolve()), BIZATLAS_V2_SEARCH_PORT=str(SEARCH_PORT))
    provider = search_env.get("BIZATLAS_V2_SEARCH_PROVIDER", "lucene")
    service = catalog = None
    try:
        if provider == "mysql":
            catalog_env = dict(env, BIZATLAS_V2_CATALOG_SEED=str(seed_path.resolve()))
            catalog = start_service("catalog-service", "catalog-service", catalog_env, logs, "-search")
            wait_ready(catalog, CATALOG_PORT)
        service = start_service("search-service", "search-service", search_env, logs)
        wait_ready(service, SEARCH_PORT)
        token = signed_token(private_key, origin, "catalog.read")
        writer = signed_token(private_key, origin, "catalog.write")
        prefix = "/api/v2/search/reference/releases"
        endpoint = f"{prefix}/{snapshot['sequence']}/modules"
        sample = endpoint + "?" + urlencode({"q": "工程变更"})
        assert request(SEARCH_PORT, sample)[0] == 401
        wrong_audience = signed_token(private_key, origin, "catalog.read", aud="different-system")
        assert request(SEARCH_PORT, sample, wrong_audience)[0] == 401
        assert request(SEARCH_PORT, sample, writer)[0] == 403
        assert request(SEARCH_PORT, sample + "&limit=26", token)[0] == 400
        assert request(SEARCH_PORT, f"{prefix}/2147483647/modules?q=PLM", token)[0] == 404
        corpus = {module["key"]: module["topic"] for module in snapshot["modules"]}
        cases = [
            ("PLM 工程变更", "manufacturing", "module.manufacturing.plm-change"),
            ("设备维修 复机", "manufacturing", "module.manufacturing.eam-maintenance"),
            ("有限产能 排程", "manufacturing", "module.manufacturing.aps-scheduling"),
            ("ITSM 服务目录", "itsm", "module.itsm.service-requests"),
            ("应用发布", "ai-application-platform", "module.ai-application-platform.release-operations"),
            ("波次出库", "wms", "module.wms.outbound"),
        ]
        paths = []
        for question, topic, expected in cases:
            path = endpoint + "?" + urlencode({"q": question, "topic": topic, "limit": 5})
            paths.append(path)
            code, result = request(SEARCH_PORT, path, token)
            assert code == 200 and result["sequence"] == snapshot["sequence"]
            assert result["sourceSha256"] == snapshot["sourceSha256"]
            keys = result["moduleKeys"]
            assert 1 <= len(keys) <= 5 and expected in keys and all(corpus[key] == topic for key in keys), (question, keys)
            assert request(SEARCH_PORT, path, token)[1]["moduleKeys"] == keys
            print(f"PASS {provider} R{snapshot['sequence']} {question} 预期模块排名 {keys.index(expected) + 1}", flush=True)
        status, result = request(SEARCH_PORT, endpoint + "?q=zzzznotabusinesstermzzz", token)
        assert status == 200 and result["moduleKeys"] == []
        print("PASS 参考模块检索权限、历史范围、主题及空结果", flush=True)
        if samples:
            durations = []
            for serial in range(samples):
                started = time.monotonic()
                assert request(SEARCH_PORT, paths[serial % len(paths)], token)[0] == 200
                durations.append((time.monotonic() - started) * 1000)
            durations.sort()
            percentiles = {f"p{p}Ms": round(durations[math.ceil(samples * p / 100) - 1], 2) for p in (50, 95, 99)}
            print(json.dumps({"provider": provider, "n": samples, **percentiles}), flush=True)
    finally:
        stop(service, catalog)


def check_openapi(seed, env, logs, origin, private_key):
    search_env = dict(env, BIZATLAS_V2_SEARCH_PROVIDER="lucene", BIZATLAS_V2_SEARCH_SEED=str(seed.resolve()),
                      BIZATLAS_V2_SEARCH_PORT=str(SEARCH_PORT))
    search = start_service("search-service", "search-service", search_env, logs, "-openapi")
    try:
        wait_ready(search, SEARCH_PORT)
        wrong_scope = signed_token(private_key, origin, "catalog.read")
        for port in (CATALOG_PORT, SEARCH_PORT):
            assert request(port, "/internal/v2/openapi")[0] == 401
            assert request(port, "/internal/v2/openapi", wrong_scope)[0] == 403
        collector = [sys.executable, str(ROOT / "v2/scripts/aggregate-openapi.py"),
                     "--service", f"catalog-service=http://127.0.0.1:{CATALOG_PORT}",
                     "--baseline", str(ROOT / "v2/contracts/openapi-reference-read.json")]
        docs_env = dict(env, BIZATLAS_V2_OPENAPI_TOKEN=signed_token(private_key, origin, "openapi.read"))
        result = subprocess.run(collector, env=docs_env, capture_output=True, text=True, timeout=25)
        assert result.returncode == 1 and "接口契约变化" in result.stderr
        with (logs / "openapi-reference-read.json").open("wb") as snapshot:
            subprocess.run(collector + ["--service", f"search-service=http://127.0.0.1:{SEARCH_PORT}"],
                           env=docs_env, stdout=snapshot, timeout=35, check=True)
        print("PASS 目录和搜索运行时 OpenAPI 聚合，认证隔离与契约缺失门禁", flush=True)
    finally:
        stop(search)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--snapshot", type=Path, required=True)
    parser.add_argument("--logs", type=Path, required=True)
    parser.add_argument("--profile", default="local-static", choices=("local-static", "nacos"))
    parser.add_argument("--verify-tracing", action="store_true")
    parser.add_argument("--verify-cache", action="store_true")
    parser.add_argument("--verify-governance", action="store_true")
    parser.add_argument("--verify-openapi", action="store_true")
    parser.add_argument("--search-only", action="store_true")
    parser.add_argument("--search-samples", type=int, default=0, choices=range(0, 121), metavar="0–120")
    args = parser.parse_args()
    args.logs.mkdir(parents=True, exist_ok=True)
    snapshot = json.loads(args.snapshot.read_bytes())
    catalog = gateway = None
    with TemporaryDirectory() as temp:
        private_key = Path(temp) / "jwt.pem"
        traces = []
        issuer, origin = start_issuer(private_key, traces)
        env = dict(os.environ, BIZATLAS_V2_ISSUER=origin,
                   BIZATLAS_V2_GATEWAY_PORT=str(GATEWAY_PORT), BIZATLAS_V2_CATALOG_PORT=str(CATALOG_PORT),
                   SPRING_PROFILES_ACTIVE=args.profile)
        if args.search_only:
            try:
                check_reference_search(snapshot, args.snapshot, env, args.logs, origin, private_key, args.search_samples)
            finally:
                issuer.shutdown()
                issuer.server_close()
            return
        if args.profile == "local-static":
            env["BIZATLAS_V2_CATALOG_SEED"] = str(args.snapshot.resolve())
        else:
            env.pop("BIZATLAS_V2_CATALOG_SEED", None)
        if args.verify_tracing:
            env.update(BIZATLAS_V2_TRACE_EXPORT_ENABLED="true", MANAGEMENT_TRACING_SAMPLING_PROBABILITY="1.0",
                       MANAGEMENT_OPENTELEMETRY_TRACING_EXPORT_OTLP_ENDPOINT=origin + "/v1/traces")
        if args.verify_cache:
            if not env.get("BIZATLAS_V2_REDIS_URL"):
                parser.error("--verify-cache requires BIZATLAS_V2_REDIS_URL")
            env.update(BIZATLAS_V2_REDIS_ENABLED="true",
                       BIZATLAS_V2_CACHE_NAMESPACE="fixture-" + secrets.token_hex(8),
                       BIZATLAS_CATALOG_CACHE_MISSINGMODULETTL="10s")
            spring = json.loads(env.get("SPRING_APPLICATION_JSON", "{}"))
            spring.setdefault("logging", {}).setdefault("level", {})["bizatlas.v2.catalog.CatalogLookupCache"] = "DEBUG"
            env["SPRING_APPLICATION_JSON"] = json.dumps(spring)
        if args.verify_governance:
            env.update(BIZATLAS_V2_CATALOG_RATE_BURST="12", BIZATLAS_V2_CATALOG_RATE_REFILL="2",
                       BIZATLAS_V2_CATALOG_RATE_PERIOD="10s")
        if args.verify_openapi:
            env["BIZATLAS_V2_OPENAPI_ENABLED"] = "true"
        try:
            catalog = start_service("catalog-service", "catalog-service", env, args.logs)
            gateway = start_service("gateway", "bizatlas-gateway", env, args.logs)
            wait_ready(catalog, CATALOG_PORT)
            wait_ready(gateway, GATEWAY_PORT)
            path, token = check(snapshot["sequence"], snapshot["sourceSha256"], origin, private_key)
            if args.verify_openapi:
                check_openapi(args.snapshot, env, args.logs, origin, private_key)
            if args.verify_cache:
                assert request(CATALOG_PORT, path, token)[0] == 200
                assert request(CATALOG_PORT, path)[0] == 401
                cold_log = (args.logs / "catalog-service.log").read_text()
                assert "目录读取 MySQL 回源" in cold_log and "目录读取 L1 命中" in cold_log
                print("PASS 冷查 MySQL、同实例 L1，暖缓存仍校验权限", flush=True)
                check_cache_bursts(path, token, snapshot, args.logs / "catalog-service.log")
            if args.verify_tracing:
                trace_id = secrets.token_hex(16)
                traceparent = f"00-{trace_id}-{secrets.token_hex(8)}-01"
                assert request(GATEWAY_PORT, path, token, {"traceparent": traceparent})[0] == 200
                for _ in range(20):
                    if check_trace(traces, bytes.fromhex(trace_id)):
                        print("PASS 两个服务导出同一 OTLP 追踪的父子 span", flush=True)
                        break
                    time.sleep(1)
                else:
                    raise AssertionError(f"OTLP 缺少网关至目录的父子 span，已接收 {len(traces)} 批")
            if args.verify_governance:
                check_rate_limit(path, origin, private_key)
            stop(catalog)
            status, body = request(GATEWAY_PORT, path, token)
            assert 500 <= status < 600
            if args.verify_governance:
                assert status == 503 and body == {"code": "CATALOG_UNAVAILABLE"}, (status, body)
            print("PASS 目录不可用时网关拒绝披露", flush=True)
            catalog = start_service("catalog-service", "catalog-service", env, args.logs, "-restart")
            wait_ready(catalog, CATALOG_PORT)
            assert request(CATALOG_PORT, path, token)[0] == 200
            restart_log = (args.logs / "catalog-service-restart.log").read_text()
            assert "已装载" in restart_log
            print("PASS 同摘要重启复用 MySQL 中的目录", flush=True)
            if args.verify_cache:
                assert "目录读取 L2 命中" in restart_log and "目录读取 MySQL 回源" not in restart_log
                print("PASS 新实例冷 L1 读取 Redis 并保持精确发行和来源", flush=True)
                stop(catalog)
                # 占住一个未监听的回环端口，复现断连且隔离共享 Redis。
                with socket.socket() as closed_redis:
                    closed_redis.bind(("127.0.0.1", 0))
                    # 给并发断连回归留足单个退避窗口。到期边界由可控单调时钟单测覆盖。
                    disconnected = dict(env, BIZATLAS_V2_REDIS_URL=f"redis://127.0.0.1:{closed_redis.getsockname()[1]}",
                                        BIZATLAS_CATALOG_CACHE_REDISREADBACKOFF="10s")
                    catalog = start_service("catalog-service", "catalog-service", disconnected, args.logs, "-redis-offline")
                    wait_ready(catalog, CATALOG_PORT)
                    token = signed_token(private_key, origin, "catalog.read")
                    status, item = request(CATALOG_PORT, path, token)
                    assert status == 200 and item["sequence"] == snapshot["sequence"]
                    assert item["moduleKey"] == MODULE and item["sourceSha256"] == snapshot["sourceSha256"]
                    offline_log = args.logs / "catalog-service-redis-offline.log"
                    check_cache_bursts(path, token, snapshot, offline_log)
                    failed_log = offline_log.read_text()
                    assert failed_log.count("Redis 读取失败") == 1
                    assert failed_log.count("目录读取 MySQL 回源") == 5
                    print("PASS 断连后仅首次尝试 Redis，授权、同键合并及未装载发行行为不变", flush=True)
        finally:
            stop(catalog, gateway)
            issuer.shutdown()
            issuer.server_close()


if __name__ == "__main__":
    main()
