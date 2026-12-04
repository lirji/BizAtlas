"""Collect authorized OpenAPI documents from the running V2 services."""

import argparse
import json
import os
import re
from pathlib import Path
from urllib.parse import urlsplit
from urllib.request import ProxyHandler, Request, build_opener

from reference_elasticsearch import NoRedirect


DOCS_PATH = "/internal/v2/openapi"
PUBLIC_PREFIX = "/api/v2/"
METHODS = {"get", "post", "put", "patch", "delete", "head", "options", "trace"}
MAX_DOCUMENT_BYTES = 1024 * 1024
OPERATION_CONTRACT = ("parameters", "requestBody", "responses", "security")
OPERATION_IDENTITY = ("operationId", "x-bizatlas-service")


def origin_of(value):
    parsed = urlsplit(value)
    if (parsed.scheme != "http" or parsed.hostname != "127.0.0.1"
            or not parsed.port or parsed.username or parsed.password
            or parsed.path not in ("", "/") or parsed.query or parsed.fragment):
        raise ValueError("OpenAPI 采集需要带端口的回环 HTTP 服务")
    return value.rstrip("/")


def fetch(client, origin, token):
    request = Request(origin + DOCS_PATH, headers={
        "Authorization": "Bearer " + token, "Accept": "application/json",
    })
    with client.open(request, timeout=12) as response:
        raw = response.read(MAX_DOCUMENT_BYTES + 1)
    if len(raw) > MAX_DOCUMENT_BYTES:
        raise ValueError("服务 OpenAPI 回执超过读取预算")
    return json.loads(raw)


def namespace_refs(value, service, components):
    if isinstance(value, list):
        return [namespace_refs(item, service, components) for item in value]
    if not isinstance(value, dict):
        return value
    result = {}
    for key, child in value.items():
        if key == "$ref":
            match = re.fullmatch(r"#/components/([^/]+)/([^/]+)", child)
            if not match or match[2] not in components.get(match[1], {}):
                raise ValueError(f"{service} 引用了未随制品交付的 OpenAPI 组件")
            result[key] = f"#/components/{match[1]}/{service}.{match[2]}"
        elif key == "security" and isinstance(child, list):
            result[key] = [{f"{service}.{name}": scopes for name, scopes in item.items()} for item in child]
        else:
            result[key] = namespace_refs(child, service, components)
    return result


def aggregate(documents):
    result = {
        "openapi": "3.1.0",
        "info": {"title": "BizAtlas V2 API", "version": "2.0.0"},
        "paths": {},
        "components": {"securitySchemes": {
            "BizAtlasBearer": {"type": "http", "scheme": "bearer", "bearerFormat": "JWT"},
        }},
        "security": [{"BizAtlasBearer": []}],
    }
    for service, origin, document in documents:
        if not document.get("openapi", "").startswith("3.1.") or not document.get("paths"):
            raise ValueError(f"{service} 缺少 OpenAPI 3.1 业务接口")
        components = document.get("components", {})
        for kind, values in components.items():
            target = result["components"].setdefault(kind, {})
            for name, value in values.items():
                target[f"{service}.{name}"] = namespace_refs(value, service, components)
        for path, source in document["paths"].items():
            if not path.startswith(PUBLIC_PREFIX) or path in result["paths"]:
                raise ValueError(f"{service} 包含内部或重复 API 路径 {path}")
            item = namespace_refs(source, service, components)
            for method in item.keys() & METHODS:
                operation = item[method]
                operation["x-bizatlas-service"] = service
                operation["servers"] = [{"url": origin}]
                if "operationId" in operation:
                    operation["operationId"] = f"{service}.{operation['operationId']}"
                if "security" in document and "security" not in operation:
                    operation["security"] = namespace_refs({"security": document["security"]}, service, components)["security"]
            result["paths"][path] = item
    return result


def changed_contract(baseline, current):
    defects = []
    if baseline.get("security") != current.get("security"):
        defects.append("全局 API 认证契约变化")
    for path, item in baseline["paths"].items():
        present = current["paths"].get(path, {})
        if present.get("parameters") != item.get("parameters"):
            defects.append(f"{path} 路径参数变化")
        for method in sorted(item.keys() & METHODS):
            before, after = item[method], present.get(method)
            fields = OPERATION_CONTRACT + tuple(field for field in OPERATION_IDENTITY if field in before)
            if after is None or any(before.get(field) != after.get(field) for field in fields):
                defects.append(f"{method.upper()} {path} 接口契约变化")
    for kind, values in baseline["components"].items():
        present = current["components"].get(kind, {})
        defects.extend(f"{kind}/{name} 组件契约变化" for name in values if values[name] != present.get(name))
    return defects


def contract_snapshot(document):
    """Keep compatibility inputs and omit environment-specific server addresses."""
    paths = {}
    for path, item in document["paths"].items():
        paths[path] = {method: {field: operation[field] for field in OPERATION_CONTRACT + OPERATION_IDENTITY
                                if field in operation}
                       for method, operation in item.items() if method in METHODS}
        if "parameters" in item:
            paths[path]["parameters"] = item["parameters"]
    return {"paths": paths, "components": document["components"], "security": document["security"]}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--service", action="append", required=True, metavar="NAME=http://127.0.0.1:PORT")
    parser.add_argument("--baseline", type=Path)
    parser.add_argument("--contract-only", action="store_true", help="输出兼容基线，省略环境地址和展示说明")
    args = parser.parse_args()
    token = os.environ.get("BIZATLAS_V2_OPENAPI_TOKEN", "")
    if not re.fullmatch(r"[A-Za-z0-9._~-]{1,8192}", token):
        parser.error("需要具备 openapi.read 权限的 V2 Bearer 令牌")
    client = build_opener(ProxyHandler({}), NoRedirect())
    services = {}
    try:
        for entry in args.service:
            service, _, value = entry.partition("=")
            if not re.fullmatch(r"[a-z][a-z0-9-]{0,39}", service) or service in services:
                raise ValueError("OpenAPI 服务名格式错误或重复")
            services[service] = origin_of(value)
        document = aggregate((name, origin, fetch(client, origin, token)) for name, origin in services.items())
        if args.baseline:
            differences = changed_contract(json.loads(args.baseline.read_bytes()), document)
            if differences:
                parser.exit(1, "\n".join(differences) + "\n")
    except (OSError, ValueError) as failed:
        parser.exit(1, str(failed) + "\n")
    if args.contract_only:
        document = contract_snapshot(document)
    print(json.dumps(document, ensure_ascii=False, indent=2, sort_keys=True))


if __name__ == "__main__":
    main()
