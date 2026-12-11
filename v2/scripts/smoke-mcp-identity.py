"""核验实际 MCP STDIO 制品对知识、图谱、公式与规划入口固定同一凭据及分流审计。"""

import argparse
import base64
from collections import Counter
from contextlib import contextmanager
from hashlib import sha256
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
from pathlib import Path
from queue import Empty, Queue
import subprocess
from tempfile import TemporaryFile
from threading import Thread
from time import monotonic
from urllib.parse import parse_qs, urlsplit

ROOT = Path(__file__).resolve().parents[2]
CASE_ID = "fixture.aps.capacity"
ROOT_REF, TARGET_REF = "fixture.plm.review@1", "fixture.plm.release@1"
GRAPH = "/api/v2/graph/reference/releases/81/path"
MEMBERS = "/api/v2/knowledge/reference/releases/81/memberships/verify"
DOMAINS = "/api/v2/knowledge/reference/releases/81/mcp/domains"
DESIGN = "/api/v2/knowledge/reference/releases/design"
PROJECT_KEY = "12345678-1234-1234-1234-123456789abc"
PROJECT = f"/api/v2/planning/projects/{PROJECT_KEY}/revisions/2"
PROJECT_EVIDENCE = PROJECT + "/evidence"
RECOMMENDATIONS = "/api/v2/planning/projects/recommendations"
TEAM = "team.fixture"
GOAL = "设计统一电商售后流程"
MODULE = "system.plm.change"
FORMULA = f"/api/v2/knowledge/reference/releases/81/calculations/{CASE_ID}/1"
ISSUER, SUBJECT = "https://fixture.invalid/issuer", "isolated-mcp-reader"
TOOLS = {"search_knowledge", "list_domains", "get_business_system", "get_capability_map", "get_knowledge",
         "get_related_knowledge", "analyze_knowledge_gaps", "export_knowledge_package",
         "read_reference_path", "calculate_reference_formula", "get_design_artifacts", "get_project_revision",
         "recommend_business_systems", "get_project_design_evidence"}
ROUTES = {
    MEMBERS: "membership", DOMAINS: "domains", GRAPH: "graph", FORMULA: "formula", DESIGN: "design",
    PROJECT: "project", RECOMMENDATIONS: "recommendations", PROJECT_EVIDENCE: "project-evidence",
}
DOMAIN_HTTP_ERROR = "V2_ASSISTANT_CATALOG_HTTP_ERROR"
DOMAIN_DIAGNOSTIC_CODES = {
    DOMAIN_HTTP_ERROR, "V2_ASSISTANT_CATALOG_REFERENCE_MISMATCH", "V2_ASSISTANT_MCP_POLICY_CHANGED",
    "V2_ASSISTANT_MCP_ARGUMENTS_INVALID", "V2_ASSISTANT_MCP_TOKEN_REQUIRED",
    "V2_ASSISTANT_UPSTREAM_RECEIPT_INCOMPLETE",
}


def exercise(jar, fixture):
    alias = base64.urlsafe_b64encode(json.dumps({"iss": ISSUER, "sub": SUBJECT}).encode()).decode().rstrip("=")
    token = f"fixture.{alias}.fixture-signature"
    inspected = []
    domains_available = True
    project_release = 81
    recommendation_release = 81
    evidence_workspace = TEAM
    policy_epoch = 1
    change_after_design = False

    class Upstream(BaseHTTPRequestHandler):
        def log_message(self, fmt, *args):
            pass

        def do_POST(self):
            body = self.rfile.read(int(self.headers.get("Content-Length", "0")))
            if self.path.startswith(RECOMMENDATIONS):
                assert json.loads(body) == {"release": 81, "context": {"goal": GOAL, "industry": "电商",
                    "background": "", "mode": "", "terminal": "", "role": "", "systems": []}}
            self.do_GET()

        def do_GET(self):
            nonlocal policy_epoch
            path = self.path.split("?")[0]
            if path in (PROJECT, RECOMMENDATIONS):
                assert parse_qs(urlsplit(self.path).query) == {"workspace": ["reference"]}
            if path == PROJECT_EVIDENCE:
                assert parse_qs(urlsplit(self.path).query) == {"workspace": [TEAM]}
            if path == DESIGN:
                assert parse_qs(urlsplit(self.path).query) == {
                    "purpose": ["RESEARCH"], "release": ["81"], "kind": ["UX_PATTERN"], "module": [MODULE],
                    "q": ["流程 & 页面"], "cursor": ["fixture.first.page"],
                }
                if change_after_design:
                    policy_epoch += 1
            same_bearer = self.headers.get("Authorization") == "Bearer " + token
            route = ROUTES.get(path, "unexpected")
            if not same_bearer or path == DOMAINS and not domains_available:
                inspected.append((route, 403, same_bearer))
                self.send_error(403)
                return
            payload = {
                MEMBERS: {"sequence": 81, "policyEpoch": policy_epoch, "references": []},
                DOMAINS: [{"id": "fixture"}],
                GRAPH: {"sequence": 81, "graphSha256": "a" * 64,
                        "paths": [{"nodes": [{"ref": ROOT_REF, "title": "评审"}, {"ref": TARGET_REF, "title": "发行"}],
                                   "edges": [{"ref": "rel.fixture.review-release@1", "source": ROOT_REF,
                                              "target": TARGET_REF, "type": "DEPENDS_ON"}]}]},
                DESIGN: {"sequence": 81, "purpose": "RESEARCH", "items": [
                    {"id": "fixture.design.page", "version": 2, "title": "评审页", "summary": "设计摘要"}],
                    "total": 2, "nextCursor": "fixture.design.page"},
                PROJECT: {"key": PROJECT_KEY, "revision": 2, "release": project_release,
                          "title": "构拟评审", "context": {"goal": "评审页设计", "systems": []}},
                RECOMMENDATIONS: {"release": recommendation_release, "candidates": [
                    {"choice": {"topic": "ecommerce", "module": "fixture.returns", "decision": "REQUIRED"},
                     "evidence": [{"ref": {"workspace": "reference", "id": "fixture.returns.rule", "version": 1}}]}],
                    "dependencies": [], "excluded": []},
                PROJECT_EVIDENCE: {"key": PROJECT_KEY, "revision": 2, "release": 81, "workspace": evidence_workspace,
                                   "context": {"goal": GOAL}, "systems": []},
                FORMULA: {"reference": {"sequence": 81, "knowledgeId": CASE_ID, "version": 1}, "definition": fixture},
            }.get(path)
            if payload is None:
                inspected.append((route, 404, same_bearer))
                self.send_error(404)
                return
            raw = json.dumps(payload).encode()
            inspected.append((route, 200, same_bearer))
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(raw)))
            self.end_headers()
            self.wfile.write(raw)

    with ThreadingHTTPServer(("127.0.0.1", 0), Upstream) as server:
        origin = f"http://127.0.0.1:{server.server_address[1]}"
        worker = Thread(target=server.serve_forever, daemon=True)
        worker.start()
        try:
            with test_client(jar, origin, token, "legacy-graph", "legacy-formula") as cli:
                call, audit = cli
                response = call("initialize", {"protocolVersion": "2025-11-25", "capabilities": {},
                    "clientInfo": {"name": "bizatlas-mcp-regression", "version": "2.0"}})
                protocol = response["result"]["protocolVersion"]
                assert protocol == "2025-11-25"
                call("notifications/initialized")
                tools = call("tools/list", {})["result"]["tools"]
                assert {tool["name"] for tool in tools} == TOOLS
                assert all(tool["annotations"]["readOnlyHint"] is True for tool in tools)
                domain_recovery = [probe_domains(call, inspected, "allowed")]
                for name, data in [
                    ("read_reference_path", {"sequence": 81, "root": ROOT_REF, "target": TARGET_REF}),
                    ("calculate_reference_formula", {"sequence": 81, "knowledgeId": CASE_ID, "version": 1,
                        "label": fixture["formulas"][0]["label"], "facts": {field["key"]: 10 for field in fixture["facts"]}}),
                ]:
                    assert not call("tools/call", {"name": name, "arguments": data})["result"].get("isError")
                design = {"release": 81, "module": MODULE, "kind": "UX_PATTERN",
                          "query": "流程 & 页面", "cursor": "fixture.first.page"}
                project = {"release": 81, "project": PROJECT_KEY, "revision": 2}
                result = mcp_payload(call, "get_design_artifacts", design)
                assert result["release"]["purpose"] == "RESEARCH"
                assert result["items"][0]["ref"] == {"workspace": "reference", "id": "fixture.design.page", "version": 2}
                result = mcp_payload(call, "get_project_revision", project)
                assert result["project"]["context"]["goal"] == "评审页设计"
                wrong_type = call("tools/call", {"name": "get_project_revision", "arguments": project | {"revision": "2"}})
                assert wrong_type["result"]["isError"]
                project_release = 82
                assert mcp_payload(call, "get_project_revision", project, denied=True)["code"]
                change_after_design = True
                policy_failure = mcp_payload(call, "get_design_artifacts", design, denied=True)
                assert "items" not in policy_failure and policy_failure["code"]
                change_after_design = False
                brief = {"release": 81, "goal": GOAL, "industry": "电商"}
                advice = mcp_payload(call, "recommend_business_systems", brief)
                assert advice["advice"]["candidates"][0]["choice"]["decision"] == "REQUIRED"
                assert advice["release"]["workspace"] == "reference"
                recommendation_release = 82
                assert mcp_payload(call, "recommend_business_systems", brief, denied=True)["code"]
                recommendation_release = 81
                request = project | {"workspace": TEAM}
                evidence = mcp_payload(call, "get_project_design_evidence", request)
                assert evidence["workspace"] == TEAM and evidence["context"]["goal"] == GOAL
                evidence_workspace = "reference"
                assert mcp_payload(call, "get_project_design_evidence", request, denied=True)["code"]
                domains_available = False
                domain_recovery.append(probe_domains(call, inspected, "denied", denied=True))
                domains_available = True
                domain_recovery.append(probe_domains(call, inspected, "restored"))
            audit.seek(0)
            log = audit.read().decode()
            audit.close()
            digest = sha256(f"{len(ISSUER)}:{ISSUER}{SUBJECT}".encode()).hexdigest()
            assert log.count("outcome=allowed principal=" + digest) == 8
            assert log.count("outcome=denied principal=unverified") == 5
            assert not any(value in log for value in (ISSUER, SUBJECT, token, "legacy-graph", "legacy-formula"))
            received = Counter(route for route, _, same_bearer in inspected if same_bearer)
            assert received == {"membership": 15, "domains": 3, "graph": 1, "formula": 1, "design": 2, "project": 2,
                                "recommendations": 2, "project-evidence": 2}
            assert len(inspected) == sum(received.values())
            # 旧入口的两个凭据不同且未提供专用凭据时，进程应在接受任何调用前停止。
            with test_client(jar, origin, "", "legacy-graph", "legacy-formula") as cli:
                call, failure_log = cli
                result = call("initialize", {}, expect_exit=True)
                assert result is None
            failure_log.close()
        finally:
            server.shutdown()
            worker.join()

    return {"state": "PASS", "provider": "LOCAL_CONTROLLED_HTTP", "protocol": protocol,
            "registeredReadOnlyTools": len(TOOLS), "sameBearerRequests": sum(received.values()),
            "allowedAudit": 8, "deniedAudit": 5, "denialRecovery": True, "domainRecoveryChecks": domain_recovery,
            "legacyConflictRejected": True,
            "exactDesignReference": True, "crossReleaseProjectRejected": True, "designPolicyChangeRejected": True,
            "referenceRecommendationReleasePinned": True, "projectEvidenceRejectsWrongWorkspace": True}


def probe_domains(call, inspected, phase, *, denied=False):
    """把授权前验、目录读取和交付复验的状态绑定到一次 STDIO 调用，诊断只保留固定字段。"""
    start, first = monotonic(), len(inspected)
    request_id = None
    try:
        reply = call("tools/call", {"name": "list_domains", "arguments": {"release": 81}})
        if type(reply.get("id")) is int:
            request_id = reply["id"]
        result = reply["result"]
        payload = json.loads(result["content"][0]["text"])
        if not isinstance(payload, dict):
            raise TypeError
        if result.get("isError"):
            code = payload.get("code")
            outcome = code if isinstance(code, str) and code in DOMAIN_DIAGNOSTIC_CODES else "UNKNOWN_TOOL_ERROR"
        elif (payload.get("items") == [{"id": "fixture"}]
              and payload.get("release", {}).get("sequence") == 81 and payload.get("nextCursor") is None):
            outcome = "OK"
        else:
            outcome = "UNEXPECTED_DOMAIN_RECEIPT"
    except Empty:
        outcome = "STDIO_RESPONSE_TIMEOUT"
    except OSError:
        outcome = "STDIO_IO_FAILURE"
    except (AssertionError, AttributeError, IndexError, KeyError, TypeError, ValueError):
        outcome = "UNEXPECTED_STDIO_RECEIPT"
    trace = inspected[first:]
    expected_trace = [("membership", 200, True), ("domains", 403 if denied else 200, True)]
    if not denied:
        expected_trace.append(("membership", 200, True))
    diagnostic = {"phase": phase, "requestId": request_id, "outcome": outcome,
                  "elapsedMs": round((monotonic() - start) * 1000), "upstream": trace}
    expected_outcome = DOMAIN_HTTP_ERROR if denied else "OK"
    if outcome != expected_outcome or trace != expected_trace:
        raise AssertionError(f"MCP list_domains {json.dumps(diagnostic, ensure_ascii=False)}")
    return diagnostic


def mcp_payload(call, name, arguments, denied=False):
    result = call("tools/call", {"name": name, "arguments": arguments})["result"]
    assert bool(result.get("isError")) is denied
    return json.loads(result["content"][0]["text"])


@contextmanager
def test_client(jar, origin, token, graph, formula):
    env = {key: value for key, value in os.environ.items()
           if not key.startswith(("BIZATLAS_V2_", "SPRING_", "OPENAI_", "DEEPSEEK_", "DASHSCOPE_"))}
    env.update(JAVA_TOOL_OPTIONS="-Xmx160m -XX:ActiveProcessorCount=2", BIZATLAS_V2_AUTHORITY_ORIGIN=origin,
               BIZATLAS_V2_AI_GRAPH_ORIGIN=origin, BIZATLAS_V2_PLANNING_ORIGIN=origin, BIZATLAS_V2_MCP_BEARER=token,
               BIZATLAS_V2_AI_GRAPH_BEARER=graph, BIZATLAS_V2_AI_FORMULA_BEARER=formula)
    # STDIO 继承运行配置时仍须与 Web 数据库和实验路由隔离。
    env.update(BIZATLAS_V2_ASSISTANT_HISTORY_ENABLED="true", BIZATLAS_V2_ASSISTANT_HISTORY_WRITE_ENABLED="true",
               BIZATLAS_V2_ASSISTANT_TASKS_ENABLED="true", BIZATLAS_V2_ASSISTANT_TEAM_MEMORY_ENABLED="true")
    java = Path(env["JAVA_HOME"]) / "bin/java" if "JAVA_HOME" in env else "java"
    log = TemporaryFile()
    process = subprocess.Popen([str(java), "-jar", str(jar), "mcp"], env=env,
                               stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=log, text=True, encoding="utf-8")
    received = Queue()
    serial = 0

    def read():
        for line in process.stdout:
            received.put(line)
        received.put(None)

    thread = Thread(target=read, daemon=True)
    thread.start()

    def call(method, params=None, expect_exit=False):
        nonlocal serial
        message = {"jsonrpc": "2.0", "method": method}
        if params is not None:
            serial += 1
            message.update(id=serial, params=params)
        process.stdin.write(json.dumps(message) + "\n")
        process.stdin.flush()
        if params is None:
            return None
        line = received.get(timeout=25)
        if expect_exit:
            assert line is None and process.wait(timeout=5) != 0
            return None
        assert line is not None, f"MCP 在 {method} 响应前结束"
        reply = json.loads(line)
        assert reply["id"] == serial
        return reply

    try:
        yield call, log
    finally:
        process.stdin.close()
        try:
            process.wait(timeout=5)
        except subprocess.TimeoutExpired:
            process.terminate()
            process.wait(timeout=5)
        thread.join()
        process.stdout.close()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    jar = ROOT / "v2/assistant-service/target/assistant-service-2.0.0-SNAPSHOT.jar"
    seed = json.loads((ROOT / "knowledge-data/product-design/calculations-seed-81.json").read_text())
    fixture = seed["metric.manufacturing.aps-scheduling@1"]
    report = exercise(jar, fixture)
    with args.output.open("x", encoding="utf-8") as stream:
        json.dump(report, stream, ensure_ascii=False, indent=2)
        stream.write("\n")


if __name__ == "__main__":
    main()
