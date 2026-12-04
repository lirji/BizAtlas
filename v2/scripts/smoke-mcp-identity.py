"""核验实际 MCP STDIO 制品对三个工具入口固定同一凭据及分流审计。"""

import argparse
import base64
from collections import Counter
from contextlib import contextmanager
from hashlib import sha256
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
from pathlib import Path
from queue import Queue
import subprocess
from tempfile import TemporaryFile
from threading import Thread

ROOT = Path(__file__).resolve().parents[2]
CASE_ID = "fixture.aps.capacity"
ROOT_REF, TARGET_REF = "fixture.plm.review@1", "fixture.plm.release@1"
GRAPH = "/api/v2/graph/reference/releases/81/path"
MEMBERS = "/api/v2/knowledge/reference/releases/81/memberships/verify"
DOMAINS = "/api/v2/knowledge/reference/releases/81/mcp/domains"
FORMULA = f"/api/v2/knowledge/reference/releases/81/calculations/{CASE_ID}/1"
ISSUER, SUBJECT = "https://fixture.invalid/issuer", "isolated-mcp-reader"
TOOLS = {"search_knowledge", "list_domains", "get_business_system", "get_capability_map", "get_knowledge",
         "get_related_knowledge", "analyze_knowledge_gaps", "export_knowledge_package",
         "read_reference_path", "calculate_reference_formula"}


def exercise(jar, fixture):
    alias = base64.urlsafe_b64encode(json.dumps({"iss": ISSUER, "sub": SUBJECT}).encode()).decode().rstrip("=")
    token = f"fixture.{alias}.fixture-signature"
    inspected = []
    domains_available = True

    class Upstream(BaseHTTPRequestHandler):
        def log_message(self, fmt, *args):
            pass

        def do_POST(self):
            self.rfile.read(int(self.headers.get("Content-Length", "0")))
            self.do_GET()

        def do_GET(self):
            path = self.path.split("?")[0]
            sent = self.headers.get("Authorization")
            inspected.append((path, sent))
            if sent != "Bearer " + token or path == DOMAINS and not domains_available:
                self.send_error(403)
                return
            payload = {
                MEMBERS: {"sequence": 81, "policyEpoch": 1, "references": []},
                DOMAINS: [{"id": "fixture"}],
                GRAPH: {"sequence": 81, "graphSha256": "a" * 64,
                        "paths": [{"nodes": [{"ref": ROOT_REF}, {"ref": TARGET_REF}], "edges": [{}]}]},
                FORMULA: {"reference": {"sequence": 81, "knowledgeId": CASE_ID, "version": 1}, "definition": fixture},
            }.get(path)
            if payload is None:
                self.send_error(404)
                return
            raw = json.dumps(payload).encode()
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
                for name, data in [
                    ("list_domains", {"release": 81}),
                    ("read_reference_path", {"sequence": 81, "root": ROOT_REF, "target": TARGET_REF}),
                    ("calculate_reference_formula", {"sequence": 81, "knowledgeId": CASE_ID, "version": 1,
                        "label": fixture["formulas"][0]["label"], "facts": {field["key"]: 10 for field in fixture["facts"]}}),
                ]:
                    assert not call("tools/call", {"name": name, "arguments": data})["result"].get("isError")
                domains_available = False
                assert call("tools/call", {"name": "list_domains", "arguments": {"release": 81}})["result"]["isError"]
                domains_available = True
                assert not call("tools/call", {"name": "list_domains", "arguments": {"release": 81}})["result"].get("isError")
            audit.seek(0)
            log = audit.read().decode()
            audit.close()
            digest = sha256(f"{len(ISSUER)}:{ISSUER}{SUBJECT}".encode()).hexdigest()
            assert log.count("outcome=allowed principal=" + digest) == 4
            assert log.count("outcome=denied principal=unverified") == 1
            assert not any(value in log for value in (ISSUER, SUBJECT, token, "legacy-graph", "legacy-formula"))
            received = Counter(path for path, sent in inspected if sent == "Bearer " + token)
            assert received == {MEMBERS: 5, DOMAINS: 3, GRAPH: 1, FORMULA: 1}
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
            "allowedAudit": 4, "deniedAudit": 1, "denialRecovery": True, "legacyConflictRejected": True}


@contextmanager
def test_client(jar, origin, token, graph, formula):
    env = {key: value for key, value in os.environ.items() if not key.startswith(("BIZATLAS_V2_", "SPRING_"))}
    env.update(JAVA_TOOL_OPTIONS="-Xmx160m -XX:ActiveProcessorCount=2", BIZATLAS_V2_AUTHORITY_ORIGIN=origin,
               BIZATLAS_V2_AI_GRAPH_ORIGIN=origin, BIZATLAS_V2_MCP_BEARER=token,
               BIZATLAS_V2_AI_GRAPH_BEARER=graph, BIZATLAS_V2_AI_FORMULA_BEARER=formula)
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
