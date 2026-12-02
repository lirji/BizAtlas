"""Exercise the real Gateway and catalog against MySQL with an ephemeral OIDC test issuer."""

import argparse
import base64
import json
import os
import subprocess
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from tempfile import TemporaryDirectory
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen

ROOT = Path(__file__).resolve().parents[2]
JAVA = str(Path(os.environ["JAVA_HOME"]) / "bin/java") if "JAVA_HOME" in os.environ else "java"
MODULE = "module.manufacturing.plm-change"
GATEWAY_PORT, CATALOG_PORT = 18811, 18812


def b64(data):
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode("ascii")


def signed_token(private_key, issuer, scope="", aud="bizatlas-v2"):
    header = {"alg": "RS256", "kid": "fixture-catalog"}
    claims = {"iss": issuer, "sub": "fixture-reader", "aud": aud, "scope": scope,
              "exp": int(time.time()) + 180}
    message = ".".join(b64(json.dumps(part, separators=(",", ":")).encode()) for part in (header, claims))
    signature = subprocess.run(["openssl", "dgst", "-sha256", "-sign", str(private_key)],
                               input=message.encode(), capture_output=True, check=True).stdout
    return message + "." + b64(signature)


def start_issuer(private_key):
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

        def log_message(self, *args):
            pass

    server = ThreadingHTTPServer(("127.0.0.1", 0), Issuer)
    origin = f"http://127.0.0.1:{server.server_port}"
    threading.Thread(target=server.serve_forever, daemon=True).start()
    return server, origin


def request(port, path, token=None, headers=None):
    fields = dict(headers or {})
    if token:
        fields["Authorization"] = "Bearer " + token
    try:
        with urlopen(Request(f"http://127.0.0.1:{port}{path}", headers=fields), timeout=8) as response:
            return response.status, json.load(response)
    except HTTPError as error:
        return error.code, None


def wait_ready(process, port):
    for _ in range(45):
        if process.poll() is not None:
            raise RuntimeError(f"服务 {port} 启动退出，详情见 smoke 日志")
        try:
            if request(port, "/actuator/health/readiness")[0] == 200:
                return
        except (URLError, TimeoutError):
            pass
        time.sleep(1)
    raise TimeoutError(f"服务 {port} readiness 超时")


def start_service(service, artifact, env, logs):
    path = ROOT / "v2" / service / "target" / (artifact + "-2.0.0-SNAPSHOT.jar")
    with (logs / (service + ".log")).open("wb") as log:
        return subprocess.Popen([JAVA, "-jar", str(path)], stdout=log, stderr=subprocess.STDOUT, env=env)


def stop(*services):
    for service in services:
        if service is not None and service.poll() is None:
            service.terminate()
            service.wait(12)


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


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--snapshot", type=Path, required=True)
    parser.add_argument("--logs", type=Path, required=True)
    parser.add_argument("--profile", default="local-static", choices=("local-static", "nacos"))
    args = parser.parse_args()
    args.logs.mkdir(parents=True, exist_ok=True)
    snapshot = json.loads(args.snapshot.read_bytes())
    catalog = gateway = None
    with TemporaryDirectory() as temp:
        private_key = Path(temp) / "jwt.pem"
        issuer, origin = start_issuer(private_key)
        env = dict(os.environ, BIZATLAS_V2_ISSUER=origin,
                   BIZATLAS_V2_GATEWAY_PORT=str(GATEWAY_PORT), BIZATLAS_V2_CATALOG_PORT=str(CATALOG_PORT),
                   SPRING_PROFILES_ACTIVE=args.profile)
        if args.profile == "local-static":
            env["BIZATLAS_V2_CATALOG_SEED"] = str(args.snapshot.resolve())
        else:
            env.pop("BIZATLAS_V2_CATALOG_SEED", None)
        try:
            catalog = start_service("catalog-service", "catalog-service", env, args.logs)
            gateway = start_service("gateway", "bizatlas-gateway", env, args.logs)
            wait_ready(catalog, CATALOG_PORT)
            wait_ready(gateway, GATEWAY_PORT)
            path, token = check(snapshot["sequence"], snapshot["sourceSha256"], origin, private_key)
            stop(catalog)
            assert 500 <= request(GATEWAY_PORT, path, token)[0] < 600
            print("PASS 目录不可用时网关拒绝披露", flush=True)
            catalog = start_service("catalog-service", "catalog-service", env, args.logs)
            wait_ready(catalog, CATALOG_PORT)
            assert request(CATALOG_PORT, path, token)[0] == 200
            assert "已装载" in (args.logs / "catalog-service.log").read_text()
            print("PASS 同摘要重启复用 MySQL 中的目录", flush=True)
        finally:
            stop(catalog, gateway)
            issuer.shutdown()
            issuer.server_close()


if __name__ == "__main__":
    main()
