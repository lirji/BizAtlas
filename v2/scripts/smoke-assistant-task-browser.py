"""Exercise Chromium through the real OIDC browser session, BFF, Assistant and disposable MySQL."""

import argparse
import base64
import hashlib
import json
import os
import re
import runpy
import subprocess
import threading
import time
from contextlib import ExitStack
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from tempfile import TemporaryDirectory
from urllib.parse import parse_qs, urlencode, urlsplit
from urllib.request import urlopen
from uuid import uuid4

HERE = Path(__file__).resolve().parent
TASK = runpy.run_path(str(HERE / "smoke-assistant-reference-tasks.py"))
FOUNDATION = TASK["FOUNDATION"]
ROOT = HERE.parent.parent
FRONTEND = ROOT / "frontend"
CLIENT = "task-browser-acceptance"


class TaskEvidenceFixture(TASK["EvidenceFixture"]):
    def do_GET(self):
        if self.path != "/api/v2/knowledge/reference/releases/head":
            super().do_GET()
        elif self.owner() is None:
            self.send_error(403)
        else:
            self.respond({"sequence": TASK["SEQUENCE"]})


def claims_token(key, claims):
    b64 = FOUNDATION["b64"]
    header = {"alg": "RS256", "kid": "fixture-catalog"}
    raw = ".".join(b64(json.dumps(part, separators=(",", ":")).encode()) for part in (header, claims))
    signature = subprocess.run(["openssl", "dgst", "-sha256", "-sign", str(key)], input=raw.encode(),
                               capture_output=True, check=True).stdout
    return raw + "." + b64(signature)


def oidc(stack, key, callback, secret, fixture):
    subprocess.run(["openssl", "genpkey", "-algorithm", "RSA", "-pkeyopt", "rsa_keygen_bits:2048", "-out", str(key)],
                   capture_output=True, check=True)
    raw = subprocess.check_output(["openssl", "rsa", "-in", str(key), "-modulus", "-noout"], text=True)
    modulus = FOUNDATION["b64"](bytes.fromhex(raw.strip().split("=", 1)[1]))
    jwks = {"keys": [{"kty": "RSA", "n": modulus, "e": "AQAB", "kid": "fixture-catalog", "use": "sig", "alg": "RS256"}]}
    codes = {}

    class Issuer(BaseHTTPRequestHandler):
        def json(self, body):
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.end_headers()
            self.wfile.write(json.dumps(body).encode())

        def do_GET(self):
            endpoint = urlsplit(self.path)
            if endpoint.path == "/.well-known/openid-configuration":
                self.json({"issuer": origin, "authorization_endpoint": origin + "/authorize", "token_endpoint": origin + "/token",
                           "jwks_uri": origin + "/jwks", "response_types_supported": ["code"],
                           "subject_types_supported": ["public"], "id_token_signing_alg_values_supported": ["RS256"]})
            elif endpoint.path == "/jwks":
                self.json(jwks)
            elif endpoint.path == "/authorize":
                parameters = {k: v[0] for k, v in parse_qs(endpoint.query).items()}
                if (parameters.get("client_id") != CLIENT or parameters.get("redirect_uri") != callback
                        or parameters.get("response_type") != "code" or parameters.get("code_challenge_method") != "S256"
                        or not {"nonce", "state", "code_challenge", "scope"} <= parameters.keys()
                        or "assistant.tools.read" in parameters["scope"].split()):
                    self.send_error(400)
                    return
                code = uuid4().hex
                codes[code] = parameters
                self.send_response(302)
                self.send_header("Location", callback + "?" + urlencode({"code": code, "state": parameters["state"]}))
                self.end_headers()
            else:
                self.send_error(404)

        def do_POST(self):
            params = {k: v[0] for k, v in parse_qs(self.rfile.read(int(self.headers["Content-Length"])).decode()).items()}
            challenge = codes.pop(params.get("code"), None)
            basic = base64.b64encode(f"{CLIENT}:{secret}".encode()).decode()
            proof = FOUNDATION["b64"](hashlib.sha256(params.get("code_verifier", "").encode()).digest())
            if (self.path != "/token" or self.headers.get("Authorization") != "Basic " + basic or not challenge
                    or params.get("grant_type") != "authorization_code" or params.get("redirect_uri") != callback
                    or challenge["code_challenge"] != proof):
                self.send_error(400)
                return
            now = int(time.time())
            scopes = challenge["scope"] + " assistant.tools.read"
            access = FOUNDATION["signed_token"](key, origin, scopes, subject="task-browser")
            fixture.identities[f"Bearer {access}"] = {"spaceId": 1, "accountId": 23}
            identity = claims_token(key, {"iss": origin, "sub": "task-browser", "aud": CLIENT, "iat": now,
                                          "exp": now + 180, "nonce": challenge["nonce"]})
            self.json({"access_token": access, "id_token": identity, "expires_in": 180, "scope": scopes, "token_type": "Bearer"})

        def log_message(self, *_):
            pass

    server = stack.enter_context(ThreadingHTTPServer(("127.0.0.1", 0), Issuer))
    origin = f"http://127.0.0.1:{server.server_port}"
    threading.Thread(target=server.serve_forever, daemon=True).start()
    stack.callback(server.shutdown)
    return origin


def read_loopback(url, process):
    for _ in range(50):
        if process.poll() is not None:
            break
        try:
            with urlopen(url, timeout=1) as response:
                if response.status == 200:
                    return
        except OSError:
            time.sleep(0.2)
    raise RuntimeError("isolated Vite failed to start")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--logs", type=Path, required=True)
    parser.add_argument("--development", action="store_true", help="Serve source modules through the Vite development proxy")
    parser.add_argument("--page", default="/assistant", help="Assistant route for Chromium")
    args = parser.parse_args()
    db_names = ["BIZATLAS_V2_ASSISTANT_HISTORY_" + field for field in ("JDBC_URL", "DB_USER", "DB_PASSWORD")]
    db = {name: os.environ.get(name, "") for name in db_names}
    if not all(db.values()) or not re.fullmatch(
            r"jdbc:mysql://127\.0\.0\.1:[0-9]{1,5}/bizatlas_v2_assistant_history_write_task_(?:final_)?smoke\?connectionTimeZone=UTC",
            db[db_names[0]]):
        parser.error("Use an isolated task smoke schema with current V009 tables and dedicated credentials.")
    args.logs.mkdir(parents=True, exist_ok=True)
    with ExitStack() as stack, TemporaryDirectory() as directory:
        fixture = stack.enter_context(ThreadingHTTPServer(("127.0.0.1", 0), TaskEvidenceFixture))
        fixture.identities = {}
        fixture.epoch, fixture.granted = 1, True
        fixture.graph_calls = fixture.exact_calls = 0
        fixture.graph_edge = "fixture.tasks.edge@1"
        fixture.barrier = fixture.fail_tool = None
        threading.Thread(target=fixture.serve_forever, daemon=True).start()
        stack.callback(fixture.shutdown)

        assistant, gateway, web = [TASK["available_port"]() for _ in range(3)]
        web_origin = f"http://127.0.0.1:{web}"
        callback = web_origin + "/login/oauth2/code/bizatlas-v2-web"
        secret = uuid4().hex
        issuer = oidc(stack, Path(directory) / "issuer.pem", callback, secret, fixture)
        dependency = f"http://127.0.0.1:{fixture.server_port}"
        env = {key: value for key, value in os.environ.items() if key in ("PATH", "HOME", "JAVA_HOME", "SYSTEMROOT")}
        env |= {"JAVA_TOOL_OPTIONS": "-Xmx256m -XX:ActiveProcessorCount=2", "BIZATLAS_V2_ISSUER": issuer}
        enabled = {"BIZATLAS_V2_ASSISTANT_PORT": str(assistant), "BIZATLAS_V2_AUTHORITY_ORIGIN": dependency,
                   "BIZATLAS_V2_AI_GRAPH_ORIGIN": dependency, "BIZATLAS_V2_ASSISTANT_HISTORY_ENABLED": "true",
                   "BIZATLAS_V2_ASSISTANT_HISTORY_WRITE_ENABLED": "true", "BIZATLAS_V2_ASSISTANT_TASKS_ENABLED": "true"}
        stack.enter_context(TASK["ready_process"](assistant, env | db | enabled, args.logs, "assistant-browser-tasks",
                                                  "assistant-service", "assistant-service", "serve"))
        key = Path(directory) / "issuer.pem"
        without_tools = FOUNDATION["signed_token"](key, issuer, TASK["SCOPES"].replace("assistant.tools.read ", ""))
        fixture.identities[f"Bearer {without_tools}"] = {"spaceId": 1, "accountId": 25}
        outcome = TASK["request"](assistant, without_tools, "GET", TASK["TASK"] + "/capabilities")
        assert outcome == (200, {"create": True, "run": False, "cancel": True})
        settings = {"SPRING_PROFILES_ACTIVE": "local-static,browser-preview", "BIZATLAS_V2_GATEWAY_PORT": str(gateway),
                    "BIZATLAS_V2_REFERENCE_ROUTES_ENABLED": "true", "BIZATLAS_V2_ASSISTANT_ROUTE_ENABLED": "true",
                    "BIZATLAS_V2_ASSISTANT_TASK_ROUTE_ENABLED": "true", "BIZATLAS_V2_WEB_ASSISTANT_TASKS_ENABLED": "true",
                    "BIZATLAS_V2_WEB_ASSISTANT_HISTORY_ENABLED": "true", "BIZATLAS_V2_WEB_ASSISTANT_HISTORY_WRITE_ENABLED": "true",
                    "BIZATLAS_V2_ASSISTANT_ORIGIN": f"http://127.0.0.1:{assistant}", "BIZATLAS_V2_AUTHORITY_ORIGIN": dependency,
                    "BIZATLAS_V2_WEB_CLIENT_ID": CLIENT,
                    "BIZATLAS_V2_WEB_CLIENT_SECRET": secret, "BIZATLAS_V2_WEB_CALLBACK": callback,
                    "BIZATLAS_V2_WEB_INSECURE_LOOPBACK": "true"}
        stack.enter_context(TASK["ready_process"](gateway, env | settings, args.logs, "gateway-browser-tasks",
                                                  "gateway", "bizatlas-gateway"))
        env |= {"VITE_BIZATLAS_V2_READING": "true", "VITE_BIZATLAS_V2_ASSISTANT_HISTORY": "true",
                "BIZATLAS_V2_WEB_ORIGIN": f"http://127.0.0.1:{gateway}", "BIZATLAS_WEB_ORIGIN": web_origin,
                "BIZATLAS_V2_TASKS_BROWSER": "1", "BIZATLAS_V2_TASKS_TEST_PATH": args.page}
        if os.environ.get("BIZATLAS_CHROMIUM_PATH"):
            env["BIZATLAS_CHROMIUM_PATH"] = os.environ["BIZATLAS_CHROMIUM_PATH"]
        vite_args = [str(FRONTEND / "node_modules/.bin/vite")]
        if args.development:
            vite_args += ["--port", str(web), "--bypass-lock"]
        else:
            web_assets = str(Path(directory) / "web")
            with (args.logs / "build.log").open("wb") as log:
                subprocess.run(["npm", "run", "build", "--", "--outDir", web_assets], cwd=FRONTEND,
                               env=env, check=True, stdout=log, stderr=subprocess.STDOUT, timeout=60)
            vite_args += ["preview", "--port", str(web), "--outDir", web_assets]
        with (args.logs / "vite.log").open("wb") as log:
            vite = subprocess.Popen(vite_args, cwd=FRONTEND, env=env, stdout=log, stderr=subprocess.STDOUT)
        stack.callback(FOUNDATION["stop"], vite)
        read_loopback(web_origin + args.page, vite)
        subprocess.run(["npm", "test", "--", "v2-assistant-reference-tasks.spec.ts",
                        "--output", str(args.logs.resolve() / "chromium")], cwd=FRONTEND, env=env, check=True, timeout=75)
    print("PASS actual Chromium OIDC/CSRF Gateway, task capabilities with original scopes, Assistant HTTP and MySQL")


if __name__ == "__main__":
    main()
