"""Verify explicitly confirmed private memories with the real Assistant and a disposable MySQL database."""

import argparse
import json
import os
import re
import runpy
import socket
import subprocess
import threading
from concurrent.futures import ThreadPoolExecutor
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from tempfile import TemporaryDirectory
from urllib.error import HTTPError
from urllib.parse import urlencode
from urllib.request import ProxyHandler, Request, build_opener
from uuid import uuid4

HERE = Path(__file__).resolve().parent
FOUNDATION = runpy.run_path(str(HERE / "smoke-foundation.py"))
PATH = "/api/v2/assistant/reference/memory/personal"
SCOPE = "assistant.history.read assistant.history.write knowledge.assistant.history knowledge.membership.read"


class Authority(BaseHTTPRequestHandler):
    """Resolve only the local test identities through the actual Assistant owner contract."""

    def do_GET(self):
        owner = self.server.owners.get(self.headers.get("Authorization"))
        if owner is None or self.path != "/api/v2/knowledge/reference/assistant-owner":
            self.send_error(403)
            return
        if self.headers.get("Authorization") == self.server.delayed_reader:
            self.server.owner_checks += 1
            if self.server.owner_checks == 2:
                self.server.final_owner_check.set()
                if not self.server.continue_owner_check.wait(5):
                    self.send_error(504)
                    return
        raw = json.dumps({"owner": owner, "policyEpoch": 1}).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def log_message(self, *_):
        pass


def request(port, token, method, route, body=None):
    request_body = json.dumps(body).encode() if body is not None else None
    command = Request(f"http://127.0.0.1:{port}{route}", data=request_body, method=method, headers={
        "Authorization": f"Bearer {token}", "Content-Type": "application/json"})
    try:
        with build_opener(ProxyHandler({})).open(command, timeout=15) as response:
            raw = response.read()
            return response.status, json.loads(raw) if raw else None
    except HTTPError as error:
        with error:
            return error.code, None


def exercise(port, upstream, owner, other_account, other_space, readonly, delayed_reader):
    def call(method, route, body=None):
        return request(port, owner, method, route, body)

    identifier = str(uuid4())
    target = f"{PATH}/{identifier}"
    command = {"category": "DECISION", "text": "仓库预约保持 100% 实名核验", "expectedRevision": 0}
    assert call("GET", PATH) == (200, [])
    assert request(port, readonly, "PUT", target, command)[0] == 403
    assert call("PUT", target, command | {"category": "UNKNOWN"})[0] == 400
    assert call("PUT", target, command | {"owner": "untrusted"})[0] == 400
    first = {"id": identifier, "category": "DECISION", "text": command["text"], "revision": 1}
    assert call("PUT", target, command) == (200, first)
    assert call("PUT", target, command) == (200, first)
    assert call("PUT", target, command | {"text": "其它内容"})[0] == 409
    assert call("GET", f"{PATH}?{urlencode({'q': '100%'})}") == (200, [first])
    assert call("GET", f"{PATH}?{urlencode({'q': '不相关'})}") == (200, [])
    for other in (other_account, other_space):
        assert request(port, other, "GET", PATH) == (200, [])
        assert request(port, other, "PUT", target, command | {"expectedRevision": 1})[0] == 404
        assert request(port, other, "DELETE", f"{target}?expectedRevision=1")[0] == 404

    def revise(text):
        update = command | {"expectedRevision": 1, "text": text}
        return update, call("PUT", target, update)

    with ThreadPoolExecutor(max_workers=2) as workers:
        attempts = list(workers.map(revise, ["仓库预约核对需批准", "仓库预约核对需复核"]))
    assert sorted(receipt[0] for _, receipt in attempts) == [200, 409]
    update, receipt = next(attempt for attempt in attempts if attempt[1][0] == 200)
    assert receipt[1]["revision"] == 2 and call("PUT", target, update) == receipt
    assert call("DELETE", f"{target}?expectedRevision=1")[0] == 409
    with ThreadPoolExecutor(max_workers=1) as worker:
        pending = worker.submit(request, port, delayed_reader, "GET", PATH)
        try:
            assert upstream.final_owner_check.wait(5)
            assert call("DELETE", f"{target}?expectedRevision=2") == (204, None)
        finally:
            upstream.continue_owner_check.set()
        assert pending.result(timeout=8)[0] == 409
    assert call("DELETE", f"{target}?expectedRevision=2") == (204, None)
    assert call("GET", PATH) == (200, [])
    assert call("PUT", target, command)[0] == 409
    assert call("PUT", target, update)[0] == 409
    return target, command


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--logs", type=Path, required=True)
    args = parser.parse_args()
    db_names = ["BIZATLAS_V2_ASSISTANT_HISTORY_" + field for field in ("JDBC_URL", "DB_USER", "DB_PASSWORD")]
    db = {name: os.environ.get(name, "") for name in db_names}
    jdbc = db[db_names[0]]
    if not all(db.values()) or not re.fullmatch(
            r"jdbc:mysql://127\.0\.0\.1:[0-9]{1,5}/bizatlas_v2_assistant_history_write_personal_memory_smoke\?connectionTimeZone=UTC", jdbc):
        parser.error("Configure the disposable loopback personal-memory smoke schema and test credentials.")
    args.logs.mkdir(parents=True, exist_ok=True)
    with socket.socket() as reservation:
        reservation.bind(("127.0.0.1", 0))
        port = reservation.getsockname()[1]
    with TemporaryDirectory() as directory, ThreadingHTTPServer(("127.0.0.1", 0), Authority) as upstream:
        key = Path(directory) / "issuer.pem"
        issuer, issuer_origin = FOUNDATION["start_issuer"](key, [])
        sign = FOUNDATION["signed_token"]
        owner, other_account, other_space = [sign(key, issuer_origin, SCOPE, subject=subject)
                                            for subject in ("owner", "neighbor", "other-space")]
        readonly = sign(key, issuer_origin, SCOPE.replace("assistant.history.write ", ""), subject="readonly-owner")
        delayed_reader = sign(key, issuer_origin, SCOPE, subject="delayed-owner")
        docs_token = sign(key, issuer_origin, "openapi.read", subject="contract-reviewer")
        upstream.owners = {
            f"Bearer {owner}": {"accountId": 17, "spaceId": 39},
            f"Bearer {readonly}": {"accountId": 17, "spaceId": 39},
            f"Bearer {delayed_reader}": {"accountId": 17, "spaceId": 39},
            f"Bearer {other_account}": {"accountId": 18, "spaceId": 39},
            f"Bearer {other_space}": {"accountId": 17, "spaceId": 40},
        }
        upstream.delayed_reader = f"Bearer {delayed_reader}"
        upstream.owner_checks = 0
        upstream.final_owner_check = threading.Event()
        upstream.continue_owner_check = threading.Event()
        threading.Thread(target=upstream.serve_forever, daemon=True).start()
        env = {key: value for key, value in os.environ.items() if key in ("JAVA_HOME", "PATH", "HOME", "SYSTEMROOT")}
        env |= db | {"JAVA_TOOL_OPTIONS": "-Xmx256m -XX:ActiveProcessorCount=2",
                     "BIZATLAS_V2_ASSISTANT_PORT": str(port), "BIZATLAS_V2_ISSUER": issuer_origin,
                     "BIZATLAS_V2_AUTHORITY_ORIGIN": f"http://127.0.0.1:{upstream.server_port}",
                     "BIZATLAS_V2_ASSISTANT_HISTORY_ENABLED": "true", "BIZATLAS_V2_ASSISTANT_HISTORY_WRITE_ENABLED": "true",
                     "BIZATLAS_V2_OPENAPI_ENABLED": "true"}
        jar = HERE.parent / "assistant-service/target/assistant-service-2.0.0-SNAPSHOT.jar"

        def start(name):
            with (args.logs / name).open("wb") as log:
                return subprocess.Popen([FOUNDATION["JAVA"], "-jar", str(jar), "serve"],
                                        env=env, stdout=log, stderr=subprocess.STDOUT)

        service = None
        try:
            service = start("assistant-personal-memory.log")
            FOUNDATION["wait_ready"](service, port)
            status, schema = request(port, docs_token, "GET", "/internal/v2/openapi")
            assert status == HTTPStatus.OK and {"put", "delete"} <= schema["paths"][PATH + "/{id}"].keys()
            (args.logs / "assistant-openapi.json").write_text(json.dumps(schema, ensure_ascii=False, indent=2) + "\n")
            identifier, original = exercise(port, upstream, owner, other_account, other_space, readonly, delayed_reader)
            FOUNDATION["stop"](service)
            service = start("assistant-personal-memory-restart.log")
            FOUNDATION["wait_ready"](service, port)
            assert request(port, owner, "GET", PATH) == (200, [])
            assert request(port, owner, "PUT", identifier, original)[0] == 409
            assert request(port, owner, "DELETE", f"{identifier}?expectedRevision=2") == (204, None)
            print("PASS personal memory HTTP/MySQL ownership, literal search, explicit confirmation, revision conflict, in-flight forget fence and restart")
        finally:
            FOUNDATION["stop"](service)
            issuer.shutdown()
            issuer.server_close()
            upstream.shutdown()


if __name__ == "__main__":
    main()
