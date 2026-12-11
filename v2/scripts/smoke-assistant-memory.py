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
MEMORY = "/api/v2/assistant/reference/memory/personal"
RELEASE = 81
POLICY_EPOCH = 1
REFERENCE = {"sequence": RELEASE, "knowledgeId": "fixture.warehouse.memory", "version": 1}
PROJECT = "50280f16-f038-4fa1-910e-c4fb8bb1235d"
PROJECT_GOAL = "持续设计仓配、售后及资金核对"
PROJECT_BACKGROUND = "构拟电商项目同时服务门店和线上"
RACE = "回合并发围栏演练"
GAP = "缺少适用规则的业务问题"
INSUFFICIENT_EVIDENCE = "INSUFFICIENT_EVIDENCE"
SCOPES = ("assistant.explain assistant.history.read assistant.history.write knowledge.assistant.context "
          "knowledge.assistant.history knowledge.membership.read knowledge.search.read production.draft.write planning.read")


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
            self.respond({"owner": self.server.owners[bearer], "policyEpoch": POLICY_EPOCH})
        elif route.path == "/api/v2/planning/projects":
            if not self.server.project_list_allowed or owner != self.server.automatic_identity:
                self.send_error(HTTPStatus.FORBIDDEN)
                return
            self.respond(self.server.projects)
        elif route.path == f"/api/v2/planning/projects/{PROJECT}/revisions/1":
            if not self.server.project_allowed or owner not in ({"spaceId": 91, "accountId": 7}, self.server.automatic_identity):
                self.send_error(HTTPStatus.FORBIDDEN)
                return
            self.respond({"key": PROJECT, "title": "统一电商规划", "release": RELEASE, "revision": 1,
                          "context": {"goal": PROJECT_GOAL, "background": PROJECT_BACKGROUND,
                                      "systems": [{"topic": "commerce", "module": "after-sales", "decision": "REQUIRED"}]}})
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


def check_personal_context(port, upstream, owner, outsider, no_read, mutable):
    """An explicit cross-session reference is local and exact. Removal fences saved and new turns."""
    personal = "/api/v2/assistant/reference/memory/personal/" + str(uuid4())
    note = "统一电商接续支持虚拟权益、商品券和渠道售后职责"
    status, memory = call(port, owner, "PUT", personal, {"category": "DECISION", "text": note, "expectedRevision": 0})
    assert status == HTTPStatus.OK and memory["revision"] == 1
    reference = {"id": memory["id"], "revision": memory["revision"]}
    other = SESSION + "/" + str(uuid4())
    assert call(port, outsider, "PUT", other, {"label": "异主工作台"})[0] == HTTPStatus.OK
    second = SESSION + "/" + str(uuid4())
    assert call(port, owner, "PUT", second, {"label": "跨会话设计"})[0] == HTTPStatus.OK
    turn_path = second + "/turns/" + str(uuid4())
    command = {"sequence": RELEASE, "question": "下一轮如何拆分售后模块", "personalMemory": reference}
    calls = len(upstream.queries)
    assert call(port, outsider, "PUT", other + "/turns/" + str(uuid4()), command)[0] == HTTPStatus.CONFLICT
    assert len(upstream.queries) == calls
    status, generated = call(port, owner, "PUT", turn_path, command)
    assert status == HTTPStatus.OK and generated["answer"]["personalMemoryReference"] == reference
    assert upstream.queries[-1]["privateRoute"] and note in upstream.queries[-1]["q"][0]
    assert note not in json.dumps(generated, ensure_ascii=False)
    assert call(port, no_read, "PUT", turn_path, command)[1]["answer"] is None
    assert call(port, no_read, "PUT", second + "/turns/" + str(uuid4()), command)[0] == HTTPStatus.FORBIDDEN

    updated = "虚拟权益只接受可核对的撤销回执"
    status, revised = call(port, owner, "PUT", personal, {"category": "DECISION", "text": updated, "expectedRevision": 1})
    assert status == HTTPStatus.OK and revised["revision"] == 2
    assert call(port, owner, "PUT", turn_path, command)[1]["answer"] is None
    assert call(port, owner, "PUT", second + "/turns/" + str(uuid4()), command)[0] == HTTPStatus.CONFLICT
    latest = dict(command, personalMemory=dict(reference, revision=2))
    used_path = second + "/turns/" + str(uuid4())
    status, used = call(port, owner, "PUT", used_path, latest)
    assert status == HTTPStatus.OK and updated in upstream.queries[-1]["q"][0]
    assert used["answer"]["personalMemoryReference"]["revision"] == 2

    assert call(port, outsider, "PUT", personal, {"category": "DECISION", "text": "异主构拟正文", "expectedRevision": 0})[0] == HTTPStatus.OK
    token = "Bearer " + mutable
    barrier = OwnerBarrier(3)
    upstream.owner_barriers = {token: barrier}
    calls = len(upstream.queries)
    try:
        with ThreadPoolExecutor(max_workers=1) as executor:
            during = executor.submit(call, port, mutable, "PUT", second + "/turns/" + str(uuid4()), command)
            try:
                assert barrier.entered.wait(5)
                upstream.owners[token] = {"spaceId": 91, "accountId": 8}
            finally:
                barrier.resume.set()
            assert during.result()[0] == HTTPStatus.CONFLICT
    finally:
        upstream.owner_barriers = {}
    assert len(upstream.queries) == calls
    assert call(port, owner, "DELETE", f"{personal}?expectedRevision=2")[0] == HTTPStatus.NO_CONTENT
    assert call(port, owner, "PUT", used_path, latest)[1]["answer"] is None
    assert call(port, owner, "PUT", second + "/turns/" + str(uuid4()), latest)[0] == HTTPStatus.CONFLICT
    print("PASS 显式个人记忆跨会话、异主及缺权限、身份变更隔离、修订和删除失效、本地检索及同键隐藏")


def check_project_context(port, upstream, owner, blocked_reader):
    """A pinned project receipt is read locally and withdrawn from history with current Planning access."""
    path = SESSION + "/" + str(uuid4())
    assert call(port, owner, "PUT", path, {"label": "建设历史"})[0] == HTTPStatus.OK
    turn = path + "/turns/" + str(uuid4())
    command = {"sequence": RELEASE, "workMode": "system-planning", "question": "如何补齐异常处理",
               "projectMemory": {"id": PROJECT, "revision": 1}}
    result_status, saved = call(port, owner, "PUT", turn, command)
    assert result_status == HTTPStatus.OK and saved["answer"]["projectContext"] is True
    project = saved["answer"]["businessTools"]["project"]
    assert project["background"] == PROJECT_BACKGROUND and project["choices"][0]["decision"] == "REQUIRED"
    assert upstream.queries[-1]["privateRoute"] and PROJECT_GOAL in upstream.queries[-1]["q"][0]
    assert PROJECT not in upstream.queries[-1]["q"][0]
    barrier = OwnerBarrier(2)
    upstream.owner_barriers = {"Bearer " + blocked_reader: barrier}
    try:
        with ThreadPoolExecutor(max_workers=1) as executor:
            pending = executor.submit(call, port, blocked_reader, "GET", path)
            try:
                assert barrier.entered.wait(5)
                upstream.project_allowed = False
            finally:
                barrier.resume.set()
            history_status, view = pending.result()
            assert history_status == HTTPStatus.OK and view["turns"][0]["answer"] is None
    finally:
        upstream.owner_barriers = {}
    assert call(port, owner, "PUT", turn, command)[1]["answer"] is None
    calls = len(upstream.queries)
    assert call(port, owner, "PUT", path + "/turns/" + str(uuid4()), command)[0] == HTTPStatus.FORBIDDEN
    assert len(upstream.queries) == calls
    print("PASS 项目精确修订、本人权限、项目上下文私有词法、规划背景选型、失权回放隐藏")


def check_automatic_memory(port, upstream, owner, other, no_read):
    """Verify confirmed-memory recall and candidate review through current bindings and MySQL."""
    settings = MEMORY + "/settings"
    candidates = MEMORY + "/candidates"
    send = lambda method, path, body=None: call(port, owner, method, path, body)
    code, initial = send("GET", settings)
    assert code == HTTPStatus.OK and initial["available"] and not initial["enabled"]
    assert call(port, no_read, "PUT", settings, {"enabled": True, "expectedRevision": 0})[0] == HTTPStatus.FORBIDDEN
    code, enabled = send("PUT", settings, {"enabled": True, "expectedRevision": initial["revision"]})
    assert code == HTTPStatus.OK and enabled["enabled"]
    assert call(port, other, "GET", candidates) == (HTTPStatus.OK, [])

    def session():
        path = SESSION + "/" + str(uuid4())
        assert send("PUT", path, {"label": "自动记忆验收会话"})[0] == HTTPStatus.OK
        return path

    def turn(path, question, follow_up=False):
        url = path + "/turns/" + str(uuid4())
        payload = {"sequence": RELEASE, "question": question, "followUp": follow_up}
        code, output = send("PUT", url, payload)
        assert code == HTTPStatus.OK, (code, output)
        return url, payload, output["answer"]

    project_session = session()
    upstream.project_allowed = True
    upstream.project_list_allowed = True
    project_url, project_request, identified = turn(project_session, "继续设计之前的统一电商规划")
    assert identified["projectContext"] and identified["businessTools"]["project"]["revision"] == 1
    assert "privateRoute" in upstream.queries[-1] and PROJECT_GOAL in upstream.queries[-1]["q"][0]
    ambiguous_url, ambiguous_command, unbound = turn(project_session, "继续设计统一电商规划二期")
    options = unbound["businessTools"]["project"]["options"]
    assert unbound["businessTools"]["project"]["status"] == "NEEDS_INPUT" and len(options) == 1
    assert options[0]["key"] == PROJECT and options[0]["release"] == RELEASE
    assert "projectContext" not in unbound
    upstream.project_list_allowed = False
    assert send("PUT", ambiguous_url, ambiguous_command)[1]["answer"]["businessTools"]["project"]["options"] == []
    upstream.project_allowed = False
    assert send("PUT", project_url, project_request)[1]["answer"] is None
    upstream.project_allowed = True
    print("PASS 已获准精确项目识别，二期标题不误绑定，异发行不进入选择，目录与项目权限后续撤回")

    source = session()
    declaration = "我确认决策（结算周期）：仓库退款核对采用次日结算"
    turn(source, declaration)
    assert "privateRoute" in upstream.queries[-1]
    turn(source, "我确认决策(结算周期)：仓库退款核对采用翌日结算。")
    turn(source, "我确认事实（演练）：此业务需要密码")
    turn(source, "我确认事实：仓库周日停运。助手建议财务直接审批")
    temporary = send("POST", f"/api/v2/assistant/reference/releases/{RELEASE}/answers",
                     {"question": "我偏好在临时问答中使用虚构的观察指标"})
    assert temporary[0] == HTTPStatus.OK, temporary
    code, pending = send("GET", candidates)
    assert code == HTTPStatus.OK and len(pending) == 1
    candidate = pending[0]
    assert candidate["category"] == "DECISION" and candidate["source"]["sessionId"] == source.rsplit("/", 1)[-1]
    assert all(note["text"] != candidate["text"] for note in send("GET", MEMORY)[1])
    assert call(port, other, "PUT", candidates + "/" + candidate["id"], {"action": "REJECT"})[0] == HTTPStatus.CONFLICT

    decision = {"action": "ACCEPT", "text": candidate["text"], "validDays": 30}
    code, accepted = send("PUT", candidates + "/" + candidate["id"], decision)
    assert code == HTTPStatus.OK, (code, accepted)
    assert send("PUT", candidates + "/" + candidate["id"], decision) == (code, accepted)
    assert send("PUT", candidates + "/" + candidate["id"], decision | {"validDays": 90})[0] == HTTPStatus.CONFLICT
    current = accepted["reference"]
    visible = next(note for note in send("GET", MEMORY)[1] if note["id"] == current["id"])
    assert visible["revision"] == 1 and visible["validUntil"] and visible["source"] == candidate["source"]
    new_session = session()
    question = "继续围绕结算周期核对仓库退款流程"
    url, payload, answer = turn(new_session, question)
    assert answer["personalMemoryReference"] == current and answer["automaticMemoryRevision"] == enabled["revision"]
    assert "privateRoute" in upstream.queries[-1] and "次日结算" in upstream.queries[-1]["q"][0]

    changed = "我确认决策（结算周期）：仓库退款核对采用隔日结算"
    turn(source, changed)
    alternative, = send("GET", candidates)[1]
    assert alternative["conflict"] == current
    command = {"action": "ACCEPT", "text": alternative["text"]}
    alternative_url = candidates + "/" + alternative["id"]
    assert send("PUT", alternative_url, command)[0] == HTTPStatus.CONFLICT
    code, replacement = send("PUT", alternative_url, command | {"replace": current})
    assert code == HTTPStatus.OK and replacement["reference"] == {"id": current["id"], "revision": 2}
    assert send("PUT", url, payload)[1]["answer"] is None

    latest = replacement["reference"]
    url, payload, answer = turn(new_session, question)
    assert answer["personalMemoryReference"] == latest
    assert send("DELETE", f"{MEMORY}/{latest['id']}?expectedRevision=2")[0] == HTTPStatus.NO_CONTENT
    assert send("PUT", url, payload)[1]["answer"] is None
    turn(source, changed + "。")
    assert send("GET", candidates) == (HTTPStatus.OK, [])
    turn(source, "结算周期仓库退款需要核查什么", follow_up=True)
    assert "隔日结算" not in upstream.queries[-1]["q"][0] and "次日结算" not in upstream.queries[-1]["q"][0]
    assert any(entry["question"] == changed for entry in send("GET", source)[1]["turns"])

    pending_source = session()
    turn(pending_source, "我偏好（统计维度）：按商品渠道观察复购指标")
    assert len(send("GET", candidates)[1]) == 1
    assert send("PUT", pending_source + "/memory", {"enabled": True, "clear": True, "expectedGeneration": 0})[0] == HTTPStatus.OK
    assert send("GET", candidates) == (HTTPStatus.OK, [])

    turn(source, "我偏好（统计维度）：按供应商渠道观察库存指标")
    candidate, = send("GET", candidates)[1]
    rejected = candidates + "/" + candidate["id"]
    assert send("PUT", rejected, {"action": "REJECT"})[0] == HTTPStatus.OK
    turn(source, "我偏好（统计维度）：按供应商渠道观察库存指标")
    assert send("GET", candidates) == (HTTPStatus.OK, [])

    status, manual = send("PUT", MEMORY + "/" + str(uuid4()), {
        "category": "FACT", "text": "按供应商渠道观察采购库存指标", "expectedRevision": 0})
    assert status == HTTPStatus.OK
    opts = session()
    _, _, override = turn(opts, "本次按供应商渠道管理采购库存指标")
    assert "personalMemoryReference" not in override
    replay, body, result = turn(opts, "供应商渠道与采购库存指标如何使用")
    assert result["personalMemoryReference"]["id"] == manual["id"]
    assert send("PUT", settings, {"enabled": False, "expectedRevision": enabled["revision"]})[0] == HTTPStatus.OK
    assert send("PUT", replay, body)[1]["answer"] is None
    assert send("GET", candidates) == (HTTPStatus.OK, [])
    print("PASS 自动记忆开关、常规回合候选、规范化去重、拒绝及临时会话隔离、来源与有效期、跨会话检索、精确冲突替换、删除及关闭回放围栏")


def loopback_port():
    with socket.socket() as reservation:
        reservation.bind(("127.0.0.1", 0))
        return reservation.getsockname()[1]


def check_gateway_context(port, upstream, owner):
    """Run both memory sources through the deployed Gateway and actual Assistant/MySQL."""
    path = SESSION + "/" + str(uuid4())
    note_path = "/api/v2/assistant/reference/memory/personal/" + str(uuid4())
    note = "当前个人偏好先核对虚拟券撤销路径"
    assert call(port, owner, "PUT", path, {"label": "网关上下文"})[0] == HTTPStatus.OK
    assert call(port, owner, "PUT", f"{path}/memory", {"enabled": True, "expectedGeneration": 0})[0] == HTTPStatus.OK
    prior = {"sequence": RELEASE, "question": "上一问已确认库存状态联动"}
    assert call(port, owner, "PUT", path + "/turns/" + str(uuid4()), prior)[0] == HTTPStatus.OK
    status, personal = call(port, owner, "PUT", note_path, {"category": "PREFERENCE", "text": note, "expectedRevision": 0})
    assert status == HTTPStatus.OK
    upstream.project_allowed = True
    ref = {"id": personal["id"], "revision": personal["revision"]}
    turn = path + "/turns/" + str(uuid4())
    command = {"sequence": RELEASE, "question": "继续补足售后边界", "followUp": True,
               "projectMemory": {"id": PROJECT, "revision": 1}, "personalMemory": ref}
    status, generated = call(port, owner, "PUT", turn, command)
    assert status == HTTPStatus.OK and generated["answer"]["personalMemoryReference"] == ref
    assert generated["answer"]["businessTools"]["project"]["background"] == PROJECT_BACKGROUND
    query = upstream.queries[-1]
    assert query["privateRoute"] and all(text in query["q"][0] for text in (prior["question"], note, PROJECT_GOAL))
    assert call(port, owner, "DELETE", f"{note_path}?expectedRevision=1")[0] == HTTPStatus.NO_CONTENT
    assert call(port, owner, "PUT", turn, command)[1]["answer"] is None
    print("PASS 真实 Gateway 转发、当前会话＋个人＋项目三源组合及删除后回放")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--logs", type=Path, required=True)
    parser.add_argument("--gateway", action="store_true", help="Also use the packaged V2 Gateway for the combined context")
    args = parser.parse_args()
    db_fields = ("JDBC_URL", "DB_USER", "DB_PASSWORD")
    db = {f"BIZATLAS_V2_ASSISTANT_HISTORY_{field}": os.environ.get(f"BIZATLAS_V2_ASSISTANT_HISTORY_{field}", "")
          for field in db_fields}
    jdbc = db["BIZATLAS_V2_ASSISTANT_HISTORY_JDBC_URL"]
    if not re.fullmatch(r"jdbc:mysql://127\.0\.0\.1:[0-9]{1,5}/bizatlas_v2_assistant_history_write_memory_smoke\?connectionTimeZone=UTC",
                        jdbc) or not all(db.values()):
        parser.error("Configure the disposable localhost ..._write_memory_smoke MySQL schema and test credentials")
    args.logs.mkdir(parents=True, exist_ok=True)
    port = loopback_port()
    with TemporaryDirectory() as directory, ThreadingHTTPServer(("127.0.0.1", 0), Dependencies) as upstream:
        key = Path(directory) / "issuer.pem"
        issuer, origin = SMOKE["start_issuer"](key, [])
        signed = SMOKE["signed_token"]
        owner = signed(key, origin, SCOPES, subject="fixture-owner")
        other = signed(key, origin, SCOPES, subject="fixture-neighbor")
        other_space = signed(key, origin, SCOPES, subject="fixture-other-space")
        wrong_scope = signed(key, origin, "assistant.history.read", subject="fixture-owner")
        openapi = signed(key, origin, "openapi.read")
        no_read = signed(key, origin, SCOPES.replace("assistant.history.read ", ""), subject="fixture-owner-write-only")
        mutable = signed(key, origin, SCOPES, subject="fixture-changing-owner")
        automatic = signed(key, origin, SCOPES, subject="fixture-automatic-owner")
        automatic_no_read = signed(key, origin, SCOPES.replace("assistant.history.read ", ""), subject="fixture-automatic-owner-write")
        automatic_identity = {"spaceId": 91, "accountId": 100 + uuid4().int % (2 ** 31)}
        blocked_readers = [signed(key, origin, SCOPES, subject=f"fixture-final-proof-{index}") for index in range(3)]
        upstream.owners = {"Bearer " + owner: {"spaceId": 91, "accountId": 7},
                           "Bearer " + other: {"spaceId": 91, "accountId": 8},
                           "Bearer " + other_space: {"spaceId": 92, "accountId": 7}}
        upstream.owners.update({"Bearer " + token: {"spaceId": 91, "accountId": 7} for token in blocked_readers})
        upstream.owners.update({"Bearer " + token: {"spaceId": 91, "accountId": 7} for token in (no_read, mutable)})
        upstream.owners.update({"Bearer " + token: automatic_identity for token in (automatic, automatic_no_read)})
        upstream.owner_barriers = {}
        upstream.project_allowed = True
        upstream.project_list_allowed = True
        upstream.automatic_identity = automatic_identity
        upstream.projects = [{"key": PROJECT, "title": "统一电商规划", "release": RELEASE, "latestRevision": 1},
                             {"key": str(uuid4()), "title": "统一电商规划", "release": RELEASE - 1, "latestRevision": 1}]
        upstream.search_entered = threading.Event()
        upstream.search_continue = threading.Event()
        upstream.queries = []
        threading.Thread(target=upstream.serve_forever, daemon=True).start()
        address = f"http://127.0.0.1:{upstream.server_port}"
        env = {key: value for key, value in os.environ.items() if key in ("JAVA_HOME", "PATH", "HOME", "SYSTEMROOT")}
        env |= db | {"JAVA_TOOL_OPTIONS": "-Xmx256m -XX:ActiveProcessorCount=2",
                     "BIZATLAS_V2_ASSISTANT_PORT": str(port), "BIZATLAS_V2_ISSUER": origin,
                     "BIZATLAS_V2_AUTHORITY_ORIGIN": address, "BIZATLAS_V2_SEARCH_ORIGIN": address, "BIZATLAS_V2_PLANNING_ORIGIN": address,
                     "BIZATLAS_V2_ASSISTANT_HISTORY_ENABLED": "true", "BIZATLAS_V2_ASSISTANT_HISTORY_WRITE_ENABLED": "true",
                     "BIZATLAS_V2_OPENAPI_ENABLED": "true", "BIZATLAS_V2_ASSISTANT_AUTOMATIC_MEMORY_ENABLED": "true"}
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
            assert {"get", "put"} <= schema["paths"][MEMORY + "/settings"].keys()
            assert "get" in schema["paths"][MEMORY + "/candidates"]
            assert "put" in schema["paths"][MEMORY + "/candidates/{id}"]
            (args.logs / "assistant-openapi.json").write_text(json.dumps(schema, ensure_ascii=False, indent=2) + "\n")
            scenario = check(port, upstream, owner, other, other_space, wrong_scope, blocked_readers)
            SMOKE["stop"](service)
            service = start("assistant-memory-restart.log")
            SMOKE["wait_ready"](service, port)
            verify_after_restart(port, owner, *scenario)
            check_personal_context(port, upstream, owner, other, no_read, mutable)
            check_project_context(port, upstream, owner, blocked_readers[0])
            if not args.gateway:
                check_automatic_memory(port, upstream, automatic, other, automatic_no_read)
            if args.gateway:
                gateway_port = loopback_port()
                gateway_args = env | {"BIZATLAS_V2_GATEWAY_PORT": str(gateway_port),
                                      "BIZATLAS_V2_REFERENCE_ROUTES_ENABLED": "true",
                                      "BIZATLAS_V2_ASSISTANT_ROUTE_ENABLED": "true",
                                      "BIZATLAS_V2_MODEL_REQUEST_RATE_BURST": "60",
                                      "BIZATLAS_V2_ASSISTANT_ORIGIN": f"http://127.0.0.1:{port}"}
                gateway = SMOKE["start_service"]("gateway", "bizatlas-gateway", gateway_args, args.logs)
                try:
                    SMOKE["wait_ready"](gateway, gateway_port)
                    check_gateway_context(gateway_port, upstream, owner)
                    check_automatic_memory(gateway_port, upstream, automatic, other, automatic_no_read)
                finally:
                    SMOKE["stop"](gateway)
            print("PASS 私有会话设置、同会话摘要与本地词法、清空与并发回合拒绝、最终身份核对时清空与三条披露路径、SSE 幂等回放、启停隔离及重启")
        finally:
            SMOKE["stop"](service)
            issuer.shutdown()
            issuer.server_close()
            upstream.shutdown()


if __name__ == "__main__":
    main()
