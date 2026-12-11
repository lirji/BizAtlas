"""Check all eight running OpenAPI providers, including the isolated write profiles."""

import argparse
import hashlib
import json
import os
import runpy
import subprocess
import sys
from contextlib import ExitStack
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from tempfile import TemporaryDirectory
from threading import Thread
from urllib.error import HTTPError
from urllib.request import ProxyHandler, Request, build_opener


HERE = Path(__file__).resolve().parent
SMOKE = runpy.run_path(str(HERE / "smoke-foundation.py"))
OPENAPI = runpy.run_path(str(HERE / "aggregate-openapi.py"))
SERVICES = (
    ("catalog-service", "CATALOG", 18812, ()),
    ("search-service", "SEARCH", 18813, ()),
    ("graph-projection", "GRAPH", 18818, ("serve",)),
    ("resource-projection", "RESOURCE", 18820, ("serve",)),
    ("knowledge-authority", "AUTHORITY", 18814, ()),
    ("assistant-service", "ASSISTANT", 18825, ("serve",)),
    ("planning-service", "PLANNING", 18822, ()),
    ("production-service", "PRODUCTION", 18824, ()),
)


def write_fixture(path, body):
    raw = json.dumps(body, ensure_ascii=False, separators=(",", ":"), sort_keys=True).encode()
    path.write_bytes(raw)
    return hashlib.sha256(raw).hexdigest()


def fixture_environment(work, snapshot, issuer):
    graph = work / "graph.json"
    asset = work / "assets.json"
    graph_data = {
        "release": {"workspace": "reference", "channel": "EXPLORE", "sequence": 81},
        "root": "fixture.graph.root@1", "maxDepth": 1,
        "nodes": [{"ref": "fixture.graph.root@1", "title": "Fixture root"},
                  {"ref": "fixture.graph.target@1", "title": "Fixture target"}],
        "edges": [{"ref": "fixture.graph.relation@1", "source": "fixture.graph.root@1",
                   "target": "fixture.graph.target@1", "type": "DEPENDS_ON"}],
    }
    graph_sha = write_fixture(graph, graph_data)
    write_fixture(graph, graph_data | {"graphSha256": graph_sha})
    asset_sha = write_fixture(asset, {"assets": [{"sequence": 81, "knowledgeId": "fixture.graph.root",
                                                "version": 1, "assetId": "fixture-v1", "sha256": "a" * 64}]})
    # Only the datastore settings supplied to this test are inherited. The fixture never calls a model.
    prefixes = ("AUTHORITY", "PLANNING", "PRODUCTION", "ASSISTANT_HISTORY")
    settings = {"BIZATLAS_V2_JDBC_URL", "BIZATLAS_V2_DB_USER", "BIZATLAS_V2_DB_PASSWORD"}
    settings.update(f"BIZATLAS_V2_{prefix}_{field}" for prefix in prefixes
                    for field in ("JDBC_URL", "DB_USER", "DB_PASSWORD"))
    env = {key: value for key, value in os.environ.items()
           if key in settings or key in ("JAVA_HOME", "PATH", "HOME", "SYSTEMROOT")}
    return env | {
        "JAVA_TOOL_OPTIONS": "-Xmx256m -XX:ActiveProcessorCount=2",
        "SPRING_PROFILES_ACTIVE": "local-static", "BIZATLAS_V2_ISSUER": issuer,
        "BIZATLAS_V2_CATALOG_SEED": str(snapshot.resolve()), "BIZATLAS_V2_SEARCH_SEED": str(snapshot.resolve()),
        "BIZATLAS_V2_SEARCH_PROVIDER": "lucene", "BIZATLAS_V2_GRAPH_SNAPSHOT": str(graph),
        "BIZATLAS_V2_GRAPH_EXPECTED_SHA256": graph_sha, "BIZATLAS_V2_NEO4J_PASSWORD": "openapi-metadata-fixture",
        "BIZATLAS_V2_RESOURCE_MANIFEST": str(asset), "BIZATLAS_V2_RESOURCE_MANIFEST_SHA256": asset_sha,
        "BIZATLAS_V2_STORAGE_PROVIDER": "local", "BIZATLAS_V2_STORAGE_DIR": str(work / "storage"),
        "BIZATLAS_V2_AUTHORITY_GOVERNANCE_ENABLED": "true", "BIZATLAS_V2_AUTHORITY_REVIEW_INTAKE_ENABLED": "true",
        "BIZATLAS_V2_PLANNING_WRITE_ENABLED": "true", "BIZATLAS_V2_PRODUCTION_DRAFT_WRITE_ENABLED": "true",
        "BIZATLAS_V2_ASSISTANT_HISTORY_ENABLED": "true", "BIZATLAS_V2_ASSISTANT_HISTORY_WRITE_ENABLED": "true",
        "BIZATLAS_V2_ASSISTANT_TEAM_MEMORY_ENABLED": "true", "BIZATLAS_V2_ASSISTANT_TASKS_ENABLED": "true",
        "BIZATLAS_V2_ASSISTANT_REMOTE_DRAFT_ENABLED": "true",
        "BIZATLAS_V2_SEARCH_PUBLICATION_READ_ENABLED": "true",
        "BIZATLAS_V2_SEARCH_PUBLICATION_INDEX": "bizatlas-v2-knowledge-sandbox-openapi",
        "BIZATLAS_V2_ELASTICSEARCH_ORIGIN": "http://127.0.0.1:19283",
        "BIZATLAS_V2_SEARCH_PUBLICATION_READ_API_KEY": "fixture",
    }


def collect(env, reports, key, issuer):
    client = build_opener(ProxyHandler({}), OPENAPI["NoRedirect"]())
    for service, prefix, port, arguments in SERVICES:
        origin = f"http://127.0.0.1:{port}"
        service_env = env | {f"BIZATLAS_V2_{prefix}_PORT": str(port), "BIZATLAS_V2_OPENAPI_ENABLED": "true"}
        command = [SMOKE["JAVA"], "-jar", str(HERE.parent / service / "target" / f"{service}-2.0.0-SNAPSHOT.jar"),
                   *arguments]
        log_path = reports / f"{service}.log"
        with log_path.open("wb") as log:
            worker = subprocess.Popen(command, env=service_env, stdout=log, stderr=subprocess.STDOUT)
        try:
            SMOKE["wait_ready"](worker, port)
            authorized = SMOKE["signed_token"](key, issuer, "openapi.read")
            other = SMOKE["signed_token"](key, issuer, "catalog.read")
            for token, expected in ((None, 401), (other, 403)):
                actual, _ = SMOKE["request"](port, OPENAPI["DOCS_PATH"], token)
                if actual != expected:
                    raise RuntimeError(f"{service} API 文档权限应返回 {expected}，实际为 {actual}")
            try:
                yield service, origin, OPENAPI["fetch"](client, origin, authorized)
            except HTTPError as failure:
                # 保留异常根因。通用日志尾部可能只剩 Servlet 过滤器栈。
                errors = [line.strip() for line in log_path.read_text(errors="replace").splitlines()
                          if " ERROR " in line or line.startswith("Caused by:")]
                for line in errors[-5:]:
                    print(line, file=sys.stderr)
                raise RuntimeError(f"{service} 无法读取授权 API 文档，HTTP {failure.code}") from failure
        finally:
            SMOKE["stop"](worker)


def gateway_routes():
    """The gateway exposes a subset of service APIs, with its own minimum scopes."""
    member = "knowledge.membership.read"
    context = member + " assistant.explain knowledge.search.read knowledge.assistant.context"
    history = member + " knowledge.assistant.history"
    history_read = history + " assistant.history.read"
    history_write = history + " assistant.history.write"
    history_edit = history_read + " assistant.history.write"
    task_context = " knowledge.assistant.context"
    session = "/api/v2/assistant/reference/sessions"
    answers = "/api/v2/assistant/reference/releases/{sequence}/answers"
    team_shares = "/api/v2/assistant/reference/memory/teams/{workspace}/shares"
    task_root = "/api/v2/assistant/reference/tasks"
    tasks = task_root + "/{taskId}"
    search = "/api/v2/search/reference/releases/{sequence}/"
    return (
        ("GET", "/api/v2/catalog/releases/{sequence}/modules/{moduleKey}", "catalog", "catalog.read"),
        ("GET", search + "modules", "search", "catalog.read"),
        ("GET", search + "knowledge", "search", member + " knowledge.search.read"),
        ("GET", search + "knowledge-page", "search", member + " knowledge.search.read"),
        ("GET", "/api/v2/graph/reference/releases/{sequence}/path", "graph", member),
        ("GET", "/api/v2/knowledge/reference/releases/head", "authority", member),
        ("GET", "/api/v2/resources/reference/releases/{sequence}/knowledge/{id}/{version}/images/{asset}",
         "resource", member + " resource.reference.read"),
        ("POST", "/api/v2/assistant/reference/graph-explanations", "assistant", member + " assistant.explain"),
        ("POST", "/api/v2/assistant/reference/releases/{sequence}/calculations/{id}/{version}",
         "assistant", member + " assistant.calculate"),
        ("POST", answers, "assistant", context),
        ("POST", answers + "/stream", "assistant", context),
        ("POST", answers + "/tools", "assistant", "assistant.explain assistant.tools.read"),
        ("GET", session, "assistant", history + " assistant.history.read"),
        ("GET", session + "/{sessionId}", "assistant", history + " assistant.history.read"),
        ("GET", session + "/{sessionId}/memory", "assistant", history + " assistant.history.read"),
        ("GET", "/api/v2/assistant/reference/memory/personal", "assistant", history + " assistant.history.read"),
        ("PUT", "/api/v2/assistant/reference/memory/personal/{id}", "assistant", history + " assistant.history.write"),
        ("DELETE", "/api/v2/assistant/reference/memory/personal/{id}", "assistant", history + " assistant.history.write"),
        ("GET", "/api/v2/assistant/reference/memory/personal/settings", "assistant", history + " assistant.history.read"),
        ("PUT", "/api/v2/assistant/reference/memory/personal/settings", "assistant", history + " assistant.history.write"),
        ("GET", "/api/v2/assistant/reference/memory/personal/candidates", "assistant", history + " assistant.history.read"),
        ("PUT", "/api/v2/assistant/reference/memory/personal/candidates/{id}", "assistant", history + " assistant.history.write"),
        ("GET", team_shares, "assistant", history_read),
        ("PUT", team_shares + "/{id}", "assistant", history_edit),
        ("DELETE", team_shares + "/{id}", "assistant", history_write),
        ("GET", task_root + "/capabilities", "assistant", history_read + task_context),
        ("GET", tasks, "assistant", history_read + task_context),
        ("PUT", tasks, "assistant", history_edit + task_context),
        ("POST", tasks + "/commands/{action}", "assistant", history_edit + task_context + " assistant.tools.read assistant.explain"),
        ("POST", tasks + "/commands/cancel", "assistant", history_write),
        ("PUT", session + "/{sessionId}", "assistant", history + " assistant.history.write"),
        ("PUT", session + "/{sessionId}/label", "assistant", history + " assistant.history.write"),
        ("PUT", session + "/{sessionId}/memory", "assistant", history + " assistant.history.write"),
        ("POST", session + "/{sessionId}/archive", "assistant", history + " assistant.history.write"),
        ("PUT", session + "/{sessionId}/turns/{turnId}", "assistant", context + " knowledge.assistant.history assistant.history.write"),
        ("PUT", session + "/{sessionId}/turns/{turnId}/stream", "assistant", context + " knowledge.assistant.history assistant.history.write"),
        ("POST", session + "/{sessionId}/turns/{turnId}/cancel", "assistant", history + " assistant.history.write"),
    )


class Upstream(BaseHTTPRequestHandler):
    """Capture only loopback fixture traffic. The read or write handler never executes."""

    def reply(self):
        raw = json.dumps({"upstream": self.server.upstream, "method": self.command, "path": self.path,
                          "forwardedBearer": bool(self.headers.get("Authorization")),
                          "forwardedIdentityHeader": self.headers.get("X-User") is not None}).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    do_GET = do_POST = do_PUT = do_DELETE = reply

    def log_message(self, *_args):
        pass


def gateway_request(client, path, method, token):
    headers = {"Content-Type": "application/json", "X-User": "fixture-ignored"}
    if token:
        headers["Authorization"] = "Bearer " + token
    body = None if method == "GET" else b"{}"
    try:
        with client.open(Request("http://127.0.0.1:18811" + path, data=body, headers=headers, method=method), timeout=8) as reply:
            return reply.status, json.load(reply)
    except HTTPError as failure:
        with failure:
            return failure.code, None


def verify_gateway(env, reports, key, issuer, contract):
    routes = gateway_routes()
    providers = {prefix.lower(): service for service, prefix, _, _ in SERVICES}
    env = env | {"BIZATLAS_V2_GATEWAY_PORT": "18811", "BIZATLAS_V2_REFERENCE_ROUTES_ENABLED": "true",
                 "BIZATLAS_V2_ASSISTANT_ROUTE_ENABLED": "true", "BIZATLAS_V2_ASSISTANT_TASK_ROUTE_ENABLED": "true"}
    client = build_opener(ProxyHandler({}), OPENAPI["NoRedirect"]())
    samples = {"sequence": 81, "version": 1, "id": "fixture.graph.root", "asset": "fixture-v1",
               "moduleKey": "module.manufacturing.plm-change", "sessionId": "fixture-session", "turnId": "fixture-turn",
               "workspace": "fixture-team", "taskId": "fixture-task", "action": "advance"}
    with ExitStack() as stack:
        for name in sorted({row[2] for row in routes}):
            server = stack.enter_context(ThreadingHTTPServer(("127.0.0.1", 0), Upstream))
            server.upstream = name
            Thread(target=server.serve_forever, daemon=True).start()
            stack.callback(server.shutdown)
            env[f"BIZATLAS_V2_{name.upper()}_ORIGIN"] = f"http://127.0.0.1:{server.server_port}"
        worker = SMOKE["start_service"]("gateway", "bizatlas-gateway", env, reports)
        stack.callback(SMOKE["stop"], worker)
        SMOKE["wait_ready"](worker, 18811)
        receipt = []
        for method, template, service, scopes in routes:
            operation = contract["paths"].get(template, {}).get(method.lower())
            if operation is None or operation["x-bizatlas-service"] != providers[service]:
                raise RuntimeError(f"{method} {template} 找不到对应的下游运行契约")
            path = template.format(**samples)
            if gateway_request(client, path, method, None)[0] != 401:
                raise RuntimeError(f"{method} {template} 未拒绝匿名请求")
            for omitted in scopes.split():
                remaining = " ".join(scope for scope in scopes.split() if scope != omitted)
                token = SMOKE["signed_token"](key, issuer, remaining)
                if gateway_request(client, path, method, token)[0] != 403:
                    raise RuntimeError(f"{method} {template} 未拒绝缺少 {omitted} 的请求")
            token = SMOKE["signed_token"](key, issuer, scopes)
            expected = {"upstream": service, "method": method, "path": path,
                        "forwardedBearer": True, "forwardedIdentityHeader": False}
            actual = gateway_request(client, path, method, token)
            if actual != (200, expected):
                raise RuntimeError(f"{method} {template} 转发回执不符：{actual}")
            receipt.append({"method": method, "path": template, "upstream": service, "scopes": scopes.split()})
    (reports / "gateway-routes.json").write_text(json.dumps(receipt, indent=2) + "\n")
    return len(receipt)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--snapshot", required=True, type=Path)
    parser.add_argument("--logs", required=True, type=Path)
    parser.add_argument("--baseline", type=Path)
    args = parser.parse_args()
    args.logs.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory() as directory:
        work = Path(directory)
        key = work / "issuer.pem"
        server, issuer = SMOKE["start_issuer"](key, [])
        try:
            env = fixture_environment(work, args.snapshot, issuer)
            with ExitStack() as stack:
                services = collect(env, args.logs, key, issuer)
                stack.callback(services.close)
                document = OPENAPI["aggregate"](services)
            contract = OPENAPI["contract_snapshot"](document)
            gateway_operations = verify_gateway(env, args.logs, key, issuer, contract)
        finally:
            server.shutdown()
            server.server_close()
    (args.logs / "openapi-contract.json").write_text(json.dumps(contract, ensure_ascii=False, indent=2, sort_keys=True) + "\n")
    if args.baseline:
        issues = OPENAPI["changed_contract"](json.loads(args.baseline.read_bytes()), contract)
        if issues:
            sys.exit("\n".join(issues))
    methods = OPENAPI["METHODS"]
    print(json.dumps({"services": len(SERVICES), "paths": len(contract["paths"]),
                      "operations": sum(len(item.keys() & methods) for item in contract["paths"].values()),
                      "gatewayOperations": gateway_operations, "authorization": [401, 403, 200]}))


if __name__ == "__main__":
    main()
