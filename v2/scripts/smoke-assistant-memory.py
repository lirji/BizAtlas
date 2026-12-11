"""Exercise session-memory ownership and clear fences through Assistant HTTP and a disposable MySQL schema."""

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
from urllib.parse import parse_qs, urlsplit
from urllib.request import ProxyHandler, Request, build_opener
from uuid import uuid4

HERE = Path(__file__).resolve().parent
SMOKE = runpy.run_path(str(HERE / "smoke-foundation.py"))
SESSION = "/api/v2/assistant/reference/sessions"
RELEASE = 81
POLICY_EPOCH = 1
REFERENCE = {"sequence": RELEASE, "knowledgeId": "fixture.warehouse.memory", "version": 1}
RACE = "回合并发围栏演练"
GAP = "缺少适用规则的业务问题"
INSUFFICIENT_EVIDENCE = "INSUFFICIENT_EVIDENCE"
SCOPES = ("assistant.explain assistant.history.read assistant.history.write knowledge.assistant.context "
          "knowledge.assistant.history knowledge.membership.read knowledge.search.read production.draft.write")


class Dependencies(BaseHTTPRequestHandler):
    """The HTTP contract fixtures supply a fixed authority receipt and inspect local retrieval inputs."""

    def respond(self, body):
        raw = json.dumps(body, ensure_ascii=False).encode()
        self.send_response(HTTPStatus.OK)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def do_GET(self):
        bearer = self.headers.get("Authorization")
        owner = self.server.owners.get(bearer)
        route = urlsplit(self.path)
        if owner is None:
            self.send_error(HTTPStatus.FORBIDDEN)
        elif route.path == "/api/v2/knowledge/reference/assistant-owner":
            barrier = self.server.owner_barriers.get(bearer)
            if barrier is not None and not barrier.passes():
                self.send_error(HTTPStatus.GATEWAY_TIMEOUT)
                return
            self.respond({"owner": owner, "policyEpoch": POLICY_EPOCH})
        elif route.path in (f"/api/v2/search/reference/releases/{RELEASE}/knowledge",
                            f"/internal/v2/search/reference/releases/{RELEASE}/knowledge"):
            query = parse_qs(route.query)
            if route.path.startswith("/internal/"):
                query["privateRoute"] = [route.path]
            self.server.queries.append(query)
            if query["q"][0].startswith(RACE):
                self.server.search_entered.set()
                if not self.server.search_continue.wait(5):
                    self.send_error(HTTPStatus.GATEWAY_TIMEOUT)
                    return
            references = [] if query["q"][0].startswith(GAP) else [REFERENCE]
            self.respond({"sequence": RELEASE, "references": references})
        else:
            self.send_error(HTTPStatus.NOT_FOUND)

    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        if self.headers.get("Authorization") not in self.server.owners:
            self.send_error(HTTPStatus.FORBIDDEN)
        elif self.path.endswith("/memberships/verify") and body == {"references": []}:
            self.respond({"sequence": RELEASE, "members": [], "policyEpoch": POLICY_EPOCH})
        elif body != {"references": ["fixture.warehouse.memory@1"]}:
            self.send_error(HTTPStatus.BAD_REQUEST)
        elif self.path.endswith("/answer-evidence"):
            self.respond({"sequence": RELEASE, "evidence": [{"reference": REFERENCE,
                          "title": "仓库退款核对", "excerpt": "仓库核对商品签收和原始退款凭据。",
                          "truncated": False, "inputSha256": "a" * 64}]})
        elif self.path.endswith("/assistant-history/verify"):
            self.respond({"sequence": RELEASE, "allowed": True, "policyEpoch": POLICY_EPOCH})
        else:
            self.send_error(HTTPStatus.NOT_FOUND)

    def log_message(self, *_):
        pass


class OwnerBarrier:
    """Hold the final Authority response while a second device changes the local memory generation."""

    def __init__(self, final_call):
        self.final_call = final_call
        self.calls = 0
        self.entered = threading.Event()
        self.resume = threading.Event()

    def passes(self):
        self.calls += 1
        if self.calls != self.final_call:
            return True
        self.entered.set()
        return self.resume.wait(5)


def call(port, token, method, path, payload=None):
    body = json.dumps(payload).encode() if payload is not None else None
    request = Request(f"http://127.0.0.1:{port}{path}", data=body, method=method, headers={
        "Authorization": "Bearer " + token, "Content-Type": "application/json"})
    opener = build_opener(ProxyHandler({}))
    try:
        with opener.open(request, timeout=20) as response:
            text = response.read().decode()
            return response.status, json.loads(text) if text and response.headers.get_content_type() == "application/json" else text
    except HTTPError as error:
        with error:
            return error.code, error.read()


def check(port, upstream, owner, other, other_space, wrong_scope, blocked_readers):
    path = f"{SESSION}/{uuid4()}"
    settings = f"{path}/memory"

    def request(method, target, payload=None):
        return call(port, owner, method, target, payload)

    def turn(question, follow_up=False, turn_id=None, stream=False):
        target = f"{path}/turns/{turn_id or uuid4()}" + ("/stream" if stream else "")
        return request("PUT", target, {"sequence": RELEASE, "question": question, "followUp": follow_up})

    assert request("PUT", path, {"label": "仓库售后记忆隔离"})[0] == HTTPStatus.OK
    assert request("GET", settings) == (HTTPStatus.OK, {"enabled": False, "configured": False, "generation": 0})
    for outsider in (other, other_space):
        assert call(port, outsider, "GET", settings)[0] == HTTPStatus.NOT_FOUND
        assert call(port, outsider, "PUT", settings, {"enabled": True})[0] == HTTPStatus.NOT_FOUND
    assert call(port, wrong_scope, "PUT", settings, {"enabled": True})[0] == HTTPStatus.FORBIDDEN
    assert request("PUT", settings, {"enabled": True, "clear": True})[0] == HTTPStatus.BAD_REQUEST
    legacy_question = "启用前的旧会话编号不应重用"
    legacy_status, legacy = turn(legacy_question)
    assert legacy_status == HTTPStatus.OK and "memoryUsage" not in legacy["answer"]
    old_followup = "未启用时的兼容追问"
    old_id = str(uuid4())
    status, before_enable = turn(old_followup, True, old_id)
    assert status == HTTPStatus.OK and before_enable["answer"]["memoryUsage"]["generation"] == 0

    enabled = {"enabled": True, "configured": True, "generation": 1}
    assert request("PUT", settings, {"enabled": True, "expectedGeneration": 0}) == (HTTPStatus.OK, enabled)
    assert request("PUT", settings, {"enabled": True}) == (HTTPStatus.OK, enabled)
    assert turn(old_followup, True, old_id)[1]["answer"] is None
    first_question = "跨仓退款按签收凭据核对"
    first_status, first = turn(first_question, follow_up=True)
    assert first_status == HTTPStatus.OK and "memoryUsage" not in first["answer"]
    assert legacy_question not in upstream.queries[-1]["q"][0]

    for index in range(9):
        assert turn(f"货位任务{index}独立安排")[0] == HTTPStatus.OK
    follow_id = str(uuid4())
    follow_question = "跨仓退款如何复核"
    status, sse = turn(follow_question, True, follow_id, stream=True)
    assert status == HTTPStatus.OK and "event:answer" in sse
    query = upstream.queries[-1]
    assert query["privateRoute"] == [f"/internal/v2/search/reference/releases/{RELEASE}/knowledge"], query
    assert query["lexicalOnly"] == ["true"] and first_question in query["q"][0], query
    before = len(upstream.queries)
    status, reused = turn(follow_question, True, follow_id)
    assert status == HTTPStatus.OK and len(upstream.queries) == before
    usage = reused["answer"]["memoryUsage"]
    assert set(usage) == {"estimatedTokens", "generation", "sourceCount"} and usage["generation"] == 1 and usage["sourceCount"] > 0

    gap_id = str(uuid4())
    status, gap = turn(GAP, True, gap_id)
    assert status == HTTPStatus.OK and gap["answer"]["status"] == INSUFFICIENT_EVIDENCE
    assert gap["answer"]["memoryUsage"]["generation"] == 1
    gap_target = f"{path}/turns/{gap_id}/production-gap?finding=0"
    assert request("GET", gap_target)[0] == HTTPStatus.OK

    # The persisted path has a reserve proof before its replay proof. Other readers start with the read proof.
    barriers = [OwnerBarrier(final_call) for final_call in (2, 3, 2)]
    upstream.owner_barriers = {"Bearer " + token: barrier for token, barrier in zip(blocked_readers, barriers)}
    with ThreadPoolExecutor(max_workers=4) as worker:
        old = worker.submit(turn, RACE, True)
        detail = worker.submit(call, port, blocked_readers[0], "GET", path)
        replay = worker.submit(call, port, blocked_readers[1], "PUT", f"{path}/turns/{follow_id}",
                               {"sequence": RELEASE, "question": follow_question, "followUp": True})
        handoff = worker.submit(call, port, blocked_readers[2], "GET", gap_target)
        try:
            assert upstream.search_entered.wait(5)
            assert all(barrier.entered.wait(4) for barrier in barriers)
            cleared = {"enabled": True, "configured": True, "generation": 2}
            assert request("PUT", settings, {"enabled": True, "clear": True, "expectedGeneration": 1}) == (HTTPStatus.OK, cleared)
            assert request("PUT", settings, {"enabled": True, "clear": True, "expectedGeneration": 1})[0] == HTTPStatus.CONFLICT
        finally:
            for barrier in barriers:
                barrier.resume.set()
            upstream.search_continue.set()
        assert old.result()[0] == HTTPStatus.CONFLICT
        read_status, history = detail.result()
        assert read_status == HTTPStatus.OK
        assert next(entry for entry in history["turns"] if entry["id"] == follow_id)["answer"] is None
        replay_status, replayed = replay.result()
        assert replay_status == HTTPStatus.OK and replayed["answer"] is None
        assert handoff.result()[0] == HTTPStatus.CONFLICT

    status, view = request("GET", path)
    assert status == HTTPStatus.OK
    turns = {entry["id"]: entry for entry in view["turns"]}
    assert turns[follow_id]["question"] == follow_question and turns[follow_id]["answer"] is None
    assert turns[legacy["id"]]["answer"] is not None
    assert turn(follow_question, True, follow_id)[1]["answer"] is None

    off = {"enabled": False, "configured": True, "generation": 3}
    assert request("PUT", settings, {"enabled": False, "expectedGeneration": 2}) == (HTTPStatus.OK, off)
    assert request("PUT", settings, {"enabled": False}) == (HTTPStatus.OK, off)
    question = "关闭记忆后的独立提问"
    status, isolated = turn(question, follow_up=True)
    assert status == HTTPStatus.OK and "memoryUsage" not in isolated["answer"] and upstream.queries[-1]["q"] == [question]
    assert request("PUT", settings, {"enabled": True, "expectedGeneration": 3})[1]["generation"] == 4
    question = "重新启用但没有可用上下文"
    assert "memoryUsage" not in turn(question, follow_up=True)[1]["answer"]
    assert upstream.queries[-1]["q"] == [question]
    return path, follow_id, follow_question


def verify_after_restart(port, token, path, cleared_id, cleared_question):
    assert call(port, token, "GET", f"{path}/memory") == (HTTPStatus.OK, {"enabled": True, "configured": True, "generation": 4})
    status, previous = call(port, token, "PUT", f"{path}/turns/{cleared_id}",
                            {"sequence": RELEASE, "question": cleared_question, "followUp": True})
    assert status == HTTPStatus.OK and previous["answer"] is None
    status, current = call(port, token, "PUT", f"{path}/turns/{uuid4()}",
                           {"sequence": RELEASE, "question": "重启后会话如何继续", "followUp": True})
    assert status == HTTPStatus.OK and current["answer"]["memoryUsage"]["generation"] == 4


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--logs", type=Path, required=True)
    args = parser.parse_args()
    db_fields = ("JDBC_URL", "DB_USER", "DB_PASSWORD")
    db = {f"BIZATLAS_V2_ASSISTANT_HISTORY_{field}": os.environ.get(f"BIZATLAS_V2_ASSISTANT_HISTORY_{field}", "")
          for field in db_fields}
    jdbc = db["BIZATLAS_V2_ASSISTANT_HISTORY_JDBC_URL"]
    if not re.fullmatch(r"jdbc:mysql://127\.0\.0\.1:[0-9]{1,5}/bizatlas_v2_assistant_history_write_memory_smoke\?connectionTimeZone=UTC",
                        jdbc) or not all(db.values()):
        parser.error("Configure the disposable localhost ..._write_memory_smoke MySQL schema and test credentials")
    args.logs.mkdir(parents=True, exist_ok=True)
    with socket.socket() as reservation:
        reservation.bind(("127.0.0.1", 0))
        port = reservation.getsockname()[1]
    with TemporaryDirectory() as directory, ThreadingHTTPServer(("127.0.0.1", 0), Dependencies) as upstream:
        key = Path(directory) / "issuer.pem"
        issuer, origin = SMOKE["start_issuer"](key, [])
        signed = SMOKE["signed_token"]
        owner = signed(key, origin, SCOPES, subject="fixture-owner")
        other = signed(key, origin, SCOPES, subject="fixture-neighbor")
        other_space = signed(key, origin, SCOPES, subject="fixture-other-space")
        wrong_scope = signed(key, origin, "assistant.history.read", subject="fixture-owner")
        openapi = signed(key, origin, "openapi.read")
        blocked_readers = [signed(key, origin, SCOPES, subject=f"fixture-final-proof-{index}") for index in range(3)]
        upstream.owners = {"Bearer " + owner: {"spaceId": 91, "accountId": 7},
                           "Bearer " + other: {"spaceId": 91, "accountId": 8},
                           "Bearer " + other_space: {"spaceId": 92, "accountId": 7}}
        upstream.owners.update({"Bearer " + token: {"spaceId": 91, "accountId": 7} for token in blocked_readers})
        upstream.owner_barriers = {}
        upstream.search_entered = threading.Event()
        upstream.search_continue = threading.Event()
        upstream.queries = []
        threading.Thread(target=upstream.serve_forever, daemon=True).start()
        address = f"http://127.0.0.1:{upstream.server_port}"
        env = {key: value for key, value in os.environ.items() if key in ("JAVA_HOME", "PATH", "HOME", "SYSTEMROOT")}
        env |= db | {"JAVA_TOOL_OPTIONS": "-Xmx256m -XX:ActiveProcessorCount=2",
                     "BIZATLAS_V2_ASSISTANT_PORT": str(port), "BIZATLAS_V2_ISSUER": origin,
                     "BIZATLAS_V2_AUTHORITY_ORIGIN": address, "BIZATLAS_V2_SEARCH_ORIGIN": address,
                     "BIZATLAS_V2_ASSISTANT_HISTORY_ENABLED": "true", "BIZATLAS_V2_ASSISTANT_HISTORY_WRITE_ENABLED": "true",
                     "BIZATLAS_V2_OPENAPI_ENABLED": "true"}
        jar = HERE.parent / "assistant-service/target/assistant-service-2.0.0-SNAPSHOT.jar"
        def start(log_name):
            with (args.logs / log_name).open("wb") as log:
                return subprocess.Popen([SMOKE["JAVA"], "-jar", str(jar), "serve"],
                                        env=env, stdout=log, stderr=subprocess.STDOUT)

        service = None
        try:
            service = start("assistant-memory.log")
            SMOKE["wait_ready"](service, port)
            schema_path = "/internal/v2/openapi"
            assert call(port, wrong_scope, "GET", schema_path)[0] == HTTPStatus.FORBIDDEN
            status, schema = call(port, openapi, "GET", schema_path)
            assert status == HTTPStatus.OK and {"get", "put"} <= schema["paths"][f"{SESSION}/{{sessionId}}/memory"].keys()
            (args.logs / "assistant-openapi.json").write_text(json.dumps(schema, ensure_ascii=False, indent=2) + "\n")
            scenario = check(port, upstream, owner, other, other_space, wrong_scope, blocked_readers)
            SMOKE["stop"](service)
            service = start("assistant-memory-restart.log")
            SMOKE["wait_ready"](service, port)
            verify_after_restart(port, owner, *scenario)
            print("PASS 私有会话设置、同会话摘要与本地词法、清空与并发回合拒绝、最终身份核对时清空与三条披露路径、SSE 幂等回放、启停隔离及重启")
        finally:
            SMOKE["stop"](service)
            issuer.shutdown()
            issuer.server_close()
            upstream.shutdown()


if __name__ == "__main__":
    main()
