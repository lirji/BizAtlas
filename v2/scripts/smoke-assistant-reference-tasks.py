"""Verify real Assistant HTTP/MySQL task recovery with isolated loopback evidence contract fixtures."""

import argparse
import json
import os
import re
import runpy
import socket
import subprocess
import threading
import time
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from tempfile import TemporaryDirectory
from urllib.error import HTTPError, URLError
from urllib.parse import parse_qs, urlsplit
from urllib.request import ProxyHandler, Request, build_opener
from uuid import uuid4

HERE = Path(__file__).resolve().parent
FOUNDATION = runpy.run_path(str(HERE / "smoke-foundation.py"))
TASK = "/api/v2/assistant/reference/tasks"
SCOPES = ("assistant.history.read assistant.history.write knowledge.membership.read "
          "knowledge.assistant.history knowledge.assistant.context assistant.tools.read assistant.explain")
SOURCE = "fixture.tasks.source@1"
TARGET = "fixture.tasks.target@1"
SEQUENCE = 81
PRIVATE_EXCERPT = "此证据原文只在权威夹具内使用"


class EvidenceFixture(BaseHTTPRequestHandler):
    """Identity, source disclosure and direction are rechecked on every applicable request."""

    def respond(self, result):
        raw = json.dumps(result).encode()
        try:
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(raw)))
            self.end_headers()
            self.wfile.write(raw)
        except (BrokenPipeError, ConnectionResetError):
            # The interrupted execution deliberately kills the Java requester.
            pass

    def owner(self):
        return self.server.identities.get(self.headers.get("Authorization"))

    def do_GET(self):
        owner = self.owner()
        route = urlsplit(self.path)
        if owner is None:
            self.send_error(403)
        elif route.path == "/api/v2/knowledge/reference/assistant-owner":
            self.respond({"owner": owner, "policyEpoch": self.server.epoch})
        elif route.path == f"/api/v2/graph/reference/releases/{SEQUENCE}/path":
            if parse_qs(route.query) != {"root": [SOURCE], "target": [TARGET]}:
                self.send_error(400)
                return
            self.server.graph_calls += 1
            self.respond({"sequence": SEQUENCE, "graphSha256": "a" * 64, "paths": [{
                "nodes": [{"ref": SOURCE, "title": "源节点"}, {"ref": TARGET, "title": "目标节点"}],
                "edges": [{"ref": self.server.graph_edge, "source": SOURCE, "target": TARGET, "type": "DEPENDS_ON"}],
            }]})
        else:
            self.send_error(404)

    def do_POST(self):
        owner = self.owner()
        if owner is None:
            self.send_error(403)
            return
        body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        refs = body.get("references", [])
        base = f"/api/v2/knowledge/reference/releases/{SEQUENCE}"
        if not refs or set(refs) - {SOURCE, TARGET}:
            self.send_error(400)
        elif self.path == base + "/assistant-history/verify":
            self.respond({"sequence": SEQUENCE, "policyEpoch": self.server.epoch, "allowed": self.server.granted})
        elif self.path == base + "/answer-evidence" and len(refs) == 1:
            self.server.exact_calls += 1
            if self.server.fail_tool == "malformed":
                self.respond({"sequence": SEQUENCE, "evidence": []})
                return
            if self.server.fail_tool == "unavailable":
                self.send_error(503)
                return
            barrier = self.server.barrier
            if barrier and not barrier.passes():
                self.send_error(504)
                return
            knowledge_id, version = refs[0].split("@")
            self.respond({"sequence": SEQUENCE, "evidence": [{
                "reference": {"sequence": SEQUENCE, "knowledgeId": knowledge_id, "version": int(version)},
                "title": "只读测试证据", "excerpt": PRIVATE_EXCERPT, "truncated": False, "inputSha256": "a" * 64,
            }]})
        else:
            self.send_error(404)

    def log_message(self, *_):
        pass


class ToolBarrier:
    def __init__(self):
        self.entered = threading.Event()
        self.release = threading.Event()

    def passes(self):
        self.entered.set()
        return self.release.wait(12)


def request(port, token, method, route, body=None):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    data = json.dumps(body).encode() if body is not None else None
    command = Request(f"http://127.0.0.1:{port}{route}", data=data, method=method, headers=headers)
    try:
        with build_opener(ProxyHandler({})).open(command, timeout=27) as response:
            raw = response.read()
            assert "no-store" in response.headers.get("Cache-Control", "")
            return response.status, json.loads(raw) if raw else None
    except HTTPError as error:
        with error:
            raw = error.read()
            return error.code, json.loads(raw) if raw and error.headers.get_content_type().endswith("json") else None


def command(port, token, path, action, revision):
    return request(port, token, "POST", f"{path}/commands/{action}?expectedRevision={revision}")


def cancel(port, token, path):
    return request(port, token, "POST", f"{path}/commands/cancel")


def create(port, token, paired=False):
    path = f"{TASK}/{uuid4()}"
    plan = {"sequence": SEQUENCE, "source": SOURCE}
    if paired:
        plan["target"] = TARGET
    status, view = request(port, token, "PUT", path, plan)
    if (status, view and view.get("revision")) != (200, 1):
        raise AssertionError(f"task create status {status}; check the isolated schema and Assistant logs")
    assert view["status"] == "READY"
    return path, plan, view


def control_and_workspace(port, fixture, owner, other, other_space, readonly, writeonly):
    path, plan, view = create(port, owner, paired=True)
    assert request(port, owner, "PUT", path, plan) == (200, view)
    assert request(port, owner, "PUT", path, plan | {"source": TARGET, "target": SOURCE})[0] == 409
    assert request(port, owner, "PUT", path, plan | {"owner": "forged"})[0] == 400
    assert request(port, None, "GET", path)[0] == 401
    assert request(port, readonly, "PUT", path, plan)[0] == 403
    assert command(port, readonly, path, "advance", 1)[0] == 403
    assert request(port, writeonly, "GET", path)[0] == 403
    assert request(port, writeonly, "PUT", path, plan)[0] == 403
    assert command(port, writeonly, path, "advance", 1)[0] == 403
    for outsider in (other, other_space):
        assert request(port, outsider, "GET", path)[0] == 404
        assert command(port, outsider, path, "advance", 1)[0] == 404

    paused = command(port, owner, path, "pause", 1)[1]
    assert paused["status"] == "PAUSED" and fixture.exact_calls == 0
    assert command(port, owner, path, "advance", paused["revision"])[0] == 409
    resumed = command(port, owner, path, "resume", paused["revision"])[1]
    assert resumed["status"] == "READY"
    assert command(port, owner, path, "resume", paused["revision"])[0] == 409

    barrier = fixture.barrier = ToolBarrier()
    with ThreadPoolExecutor(max_workers=1) as pool:
        pending = pool.submit(command, port, owner, path, "advance", resumed["revision"])
        try:
            assert barrier.entered.wait(5)
            assert command(port, owner, path, "advance", resumed["revision"])[0] == 409
            running = request(port, owner, "GET", path)[1]
            assert running["status"] == "RUNNING" and running["receipts"] == []
            pause = command(port, owner, path, "pause", running["revision"])[1]
            assert pause["status"] == "PAUSED"
        finally:
            barrier.release.set()
            fixture.barrier = None
        assert pending.result(timeout=8) == (200, pause)
    assert fixture.exact_calls == 1 and request(port, owner, "GET", path) == (200, pause)
    resumed = command(port, owner, path, "resume", pause["revision"])[1]
    first = command(port, owner, path, "advance", resumed["revision"])[1]
    assert first["nextStep"] == 1 and [item["index"] for item in first["receipts"]] == [0]
    assert PRIVATE_EXCERPT not in json.dumps(first, ensure_ascii=False)
    return path, first


def failures_and_revocation(port, fixture, owner, writeonly):
    path, _, _ = create(port, owner)
    revision = 1
    try:
        for attempt in range(1, 4):
            fixture.fail_tool = "malformed" if attempt == 1 else "unavailable"
            fail = command(port, owner, path, "advance", revision)[1]
            assert fail["status"] == "FAILED" and fail["recoverable"] == (attempt < 3)
            assert fail["attempts"] == attempt and fail["receipts"] == []
            revision = fail["revision"]
    finally:
        fixture.fail_tool = False
    assert fail["failureCode"] == "V2_TASK_ATTEMPTS_EXHAUSTED"
    assert command(port, owner, path, "advance", revision)[0] == 409
    assert cancel(port, owner, path) == (204, None)
    cancelled = request(port, owner, "GET", path)[1]
    assert cancelled["status"] == "CANCELLED"
    assert command(port, owner, path, "advance", cancelled["revision"])[0] == 409

    path, _, initial = create(port, owner)
    barrier = fixture.barrier = ToolBarrier()
    with ThreadPoolExecutor(max_workers=1) as pool:
        pending = pool.submit(command, port, owner, path, "advance", initial["revision"])
        try:
            assert barrier.entered.wait(5)
            fixture.granted = False
            assert request(port, owner, "GET", path)[0] == 403
            assert cancel(port, writeonly, path) == (204, None)
            assert cancel(port, writeonly, path) == (204, None)
        finally:
            barrier.release.set()
            fixture.barrier = None
        assert pending.result(timeout=8)[0] == 403
    fixture.granted = True
    cancelled = request(port, owner, "GET", path)[1]
    assert cancelled["status"] == "CANCELLED" and cancelled["receipts"] == []


def available_port():
    with socket.socket() as reservation:
        reservation.bind(("127.0.0.1", 0))
        return reservation.getsockname()[1]


def enabled_process(env, directory, label, module, artifact, *args):
    jar = HERE.parent / module / "target" / f"{artifact}-2.0.0-SNAPSHOT.jar"
    with (directory / f"{label}.log").open("wb") as log:
        return subprocess.Popen([FOUNDATION["JAVA"], "-jar", str(jar), *args], env=env, stdout=log, stderr=subprocess.STDOUT)


@contextmanager
def ready_process(port, *args):
    process = enabled_process(*args)
    try:
        FOUNDATION["wait_ready"](process, port)
        yield process
    finally:
        FOUNDATION["stop"](process)


def interrupted_read(port, fixture, owner, process, path, revision):
    barrier = fixture.barrier = ToolBarrier()
    with ThreadPoolExecutor(max_workers=1) as pool:
        pending = pool.submit(command, port, owner, path, "advance", revision)
        try:
            assert barrier.entered.wait(5)
            running = request(port, owner, "GET", path)[1]
            assert running["status"] == "RUNNING" and not running["recoverable"]
            process.kill()
            process.wait(timeout=5)
        finally:
            barrier.release.set()
            fixture.barrier = None
        try:
            pending.result(timeout=5)
            raise AssertionError("killed process returned a task receipt")
        except (URLError, ConnectionError, TimeoutError, OSError):
            pass
    return running


def after_restart(port, owner, fixture, path, running):
    restored = request(port, owner, "GET", path)[1]
    assert restored["receipts"] == running["receipts"] and restored["revision"] == running["revision"]
    deadline = time.monotonic() + 35
    while not restored["recoverable"] and time.monotonic() < deadline:
        assert command(port, owner, path, "advance", restored["revision"])[0] == 409
        time.sleep(0.5)
        restored = request(port, owner, "GET", path)[1]
    assert restored["recoverable"]
    second = command(port, owner, path, "advance", restored["revision"])[1]
    assert second["nextStep"] == 2 and [item["index"] for item in second["receipts"]] == [0, 1]
    complete = command(port, owner, path, "advance", second["revision"])[1]
    assert complete["status"] == "COMPLETED" and complete["nextStep"] == 3 and fixture.graph_calls == 1
    assert [(item["tool"], item["resultCount"]) for item in complete["receipts"]] == [
        ("read_reference_version", 1), ("read_reference_version", 1), ("read_reference_path", 1)]
    assert command(port, owner, path, "advance", second["revision"])[0] == 409
    assert cancel(port, owner, path)[0] == 409

    # An unrelated policy change allows stable exact receipts, but an altered route cannot replay.
    fixture.epoch += 1
    assert request(port, owner, "GET", path) == (200, complete)
    fixture.graph_edge = "fixture.tasks.altered-edge@1"
    assert request(port, owner, "GET", path)[0] == 409
    fixture.graph_edge = "fixture.tasks.edge@1"
    assert request(port, owner, "GET", path) == (200, complete)
    return complete


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--logs", type=Path, required=True)
    args = parser.parse_args()
    db_keys = ["BIZATLAS_V2_ASSISTANT_HISTORY_" + field for field in ("JDBC_URL", "DB_USER", "DB_PASSWORD")]
    db = {key: os.environ.get(key, "") for key in db_keys}
    if not all(db.values()) or not re.fullmatch(
            r"jdbc:mysql://127\.0\.0\.1:[0-9]{1,5}/bizatlas_v2_assistant_history_write_task_(?:final_)?smoke\?connectionTimeZone=UTC",
            db[db_keys[0]]):
        parser.error("Configure disposable loopback task smoke schema, restricted user, and V009 tables.")
    args.logs.mkdir(parents=True, exist_ok=True)
    port, gateway_port = available_port(), available_port()
    with TemporaryDirectory() as directory, ThreadingHTTPServer(("127.0.0.1", 0), EvidenceFixture) as fixture:
        key = Path(directory) / "issuer.pem"
        issuer, issuer_origin = FOUNDATION["start_issuer"](key, [])
        sign = FOUNDATION["signed_token"]
        owner, other, other_space = [sign(key, issuer_origin, SCOPES, subject=subject)
                                     for subject in ("owner", "neighbor", "different-workspace")]
        readonly = sign(key, issuer_origin, SCOPES.replace("assistant.history.write ", ""), subject="readonly")
        writeonly = sign(key, issuer_origin, SCOPES.replace("assistant.history.read ", ""), subject="writeonly")
        openapi = sign(key, issuer_origin, "openapi.read", subject="contract-reader")
        fixture.identities = {f"Bearer {token}": {"spaceId": space, "accountId": account}
                              for token, space, account in [(owner, 1, 1), (readonly, 1, 1), (writeonly, 1, 1),
                                                            (other, 1, 2), (other_space, 2, 1)]}
        fixture.epoch = 1
        fixture.granted = True
        fixture.graph_calls = fixture.exact_calls = 0
        fixture.graph_edge = "fixture.tasks.edge@1"
        fixture.barrier = None
        fixture.fail_tool = False
        threading.Thread(target=fixture.serve_forever, daemon=True).start()
        env = {k: v for k, v in os.environ.items() if k in ("JAVA_HOME", "PATH", "HOME", "SYSTEMROOT")}
        dependency_origin = f"http://127.0.0.1:{fixture.server_port}"
        env |= db | {"JAVA_TOOL_OPTIONS": "-Xmx256m -XX:ActiveProcessorCount=2", "BIZATLAS_V2_ISSUER": issuer_origin,
                     "BIZATLAS_V2_ASSISTANT_PORT": str(port), "BIZATLAS_V2_AUTHORITY_ORIGIN": dependency_origin,
                     "BIZATLAS_V2_AI_GRAPH_ORIGIN": dependency_origin, "BIZATLAS_V2_OPENAPI_ENABLED": "true",
                     "BIZATLAS_V2_ASSISTANT_HISTORY_ENABLED": "true", "BIZATLAS_V2_ASSISTANT_HISTORY_WRITE_ENABLED": "true"}
        assistant = ("assistant-service", "assistant-service", "serve")
        try:
            with ready_process(port, env, args.logs, "assistant-tasks-disabled", *assistant):
                assert request(port, owner, "GET", f"{TASK}/{uuid4()}")[0] == 404
            env["BIZATLAS_V2_ASSISTANT_TASKS_ENABLED"] = "true"
            with ready_process(port, env, args.logs, "assistant-tasks", *assistant) as process:
                api_status, schema = request(port, openapi, "GET", "/internal/v2/openapi")
                assert api_status == 200 and {"get", "put"} <= schema["paths"][f"{TASK}/{{taskId}}"].keys()
                assert "post" in schema["paths"][f"{TASK}/{{taskId}}/commands/{{action}}"]
                assert "post" in schema["paths"][f"{TASK}/{{taskId}}/commands/cancel"]
                (args.logs / "assistant-tasks-openapi.json").write_text(json.dumps(schema, ensure_ascii=False, indent=2) + "\n")
                path, first = control_and_workspace(port, fixture, owner, other, other_space, readonly, writeonly)
                running = interrupted_read(port, fixture, owner, process, path, first["revision"])
            with ready_process(port, env, args.logs, "assistant-tasks-restarted", *assistant):
                complete = after_restart(port, owner, fixture, path, running)
                gateway_env = env | {"BIZATLAS_V2_GATEWAY_PORT": str(gateway_port),
                                     "BIZATLAS_V2_REFERENCE_ROUTES_ENABLED": "true",
                                     "BIZATLAS_V2_ASSISTANT_ROUTE_ENABLED": "true",
                                     "BIZATLAS_V2_ASSISTANT_TASK_ROUTE_ENABLED": "true",
                                     "BIZATLAS_V2_ASSISTANT_ORIGIN": f"http://127.0.0.1:{port}"}
                with ready_process(gateway_port, gateway_env, args.logs, "task-gateway", "gateway", "bizatlas-gateway"):
                    gateway_result = request(gateway_port, owner, "GET", path)
                    assert gateway_result == (200, complete), gateway_result[0]
                    assert request(gateway_port, None, "GET", path)[0] == 401
                    assert command(gateway_port, readonly, path, "advance", complete["revision"])[0] == 403
                    assert command(gateway_port, writeonly, path, "advance", complete["revision"])[0] == 403
                    assert request(gateway_port, writeonly, "PUT", path, {"sequence": SEQUENCE, "source": SOURCE,
                                                                     "target": TARGET})[0] == 403
                failures_and_revocation(port, fixture, owner, writeonly)
            print("PASS task HTTP/MySQL, separate flag, strict plan, same-key, owner/workspace, pause/resume/cancel, "
                  "in-flight/duplicate fence, SIGKILL recovery, graph replay under policy change, malformed replies, bounded retries, "
                  "revocation with bodyless cancel, Gateway read/write scopes")
        finally:
            issuer.shutdown()
            issuer.server_close()
            fixture.shutdown()


if __name__ == "__main__":
    main()
