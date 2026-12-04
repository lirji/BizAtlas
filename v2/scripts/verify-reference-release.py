"""Verify the live projections for one frozen BizAtlas reference release."""

import argparse
from hashlib import sha256
import json
import os
from pathlib import Path
import re
import subprocess
import sys
from urllib.parse import urlsplit
from urllib.request import HTTPRedirectHandler, ProxyHandler, Request, build_opener


ROOT = Path(__file__).resolve().parents[1]
MAX_ASSET_BYTES = 8 * 1024 * 1024
SHA256 = re.compile(r"[a-f0-9]{64}")
KNOWLEDGE_ID = re.compile(r"[a-z][a-z0-9-]*(?:\.[a-z][a-z0-9-]*)+")
ASSET_ID = re.compile(r"[a-z][a-z0-9-]{1,60}-v[1-9][0-9]{0,3}")


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


def require(condition, message):
    if not condition:
        raise ValueError(message)


def read_document(path):
    with path.open("rb") as stream:
        raw = stream.read(MAX_ASSET_BYTES + 1)
    require(len(raw) <= MAX_ASSET_BYTES, "对账来源文件超出读取预算")
    return json.loads(raw), sha256(raw).hexdigest()


def projection(module, action, path):
    java_home = os.environ.get("JAVA_HOME")
    java = str(Path(java_home) / "bin/java") if java_home else "java"
    jar = ROOT / module / "target" / f"{module}-2.0.0-SNAPSHOT.jar"
    require(jar.is_file(), f"缺少 {module} 制品")
    response = subprocess.run([java, "-jar", str(jar), action, str(path.resolve())],
                              check=False, capture_output=True, timeout=25)
    require(response.returncode == 0, f"{module} 无法读取实际投影")
    return json.loads(response.stdout)


def gateway_reader(origin, *, token=None):
    endpoint = urlsplit(origin)
    require(endpoint.scheme == "http" and endpoint.hostname == "127.0.0.1"
            and endpoint.port and not any((endpoint.path, endpoint.query, endpoint.fragment,
                                          endpoint.username, endpoint.password)), "对账需配置回环网关地址")
    if token is None:
        token = os.environ.get("BIZATLAS_V2_RELEASE_READ_BEARER", "")
    require(token != "" and token.isascii() and not any(char.isspace() for char in token), "缺少参考对账令牌")
    opener = build_opener(ProxyHandler({}), NoRedirect())

    def read(path, media_type, limit):
        with opener.open(Request(origin + path, headers={"Authorization": "Bearer " + token}), timeout=10) as reply:
            require(reply.headers.get_content_type() == media_type, "网关响应的媒体类型不符")
            data = reply.read(limit + 1)
        require(len(data) <= limit, "网关响应超出读取预算")
        return data

    return read


def assets_for_release(manifest, sequence):
    assets = [item for item in manifest["assets"] if item["sequence"] == sequence]
    require(0 < len(assets) <= 50, "清单需含本发行一至五十项素材")
    for item in assets:
        require(len(item["knowledgeId"]) <= 191 and KNOWLEDGE_ID.fullmatch(item["knowledgeId"])
                and type(item["version"]) is int and 0 < item["version"] <= 9_999_999_999
                and ASSET_ID.fullmatch(item["assetId"]) and SHA256.fullmatch(item["sha256"]), "素材登记不符合精确引用约定")
    return assets


def verify(args):
    catalog, _ = read_document(args.catalog)
    sequence = catalog["sequence"]
    require(type(sequence) is int and 0 < sequence <= 999_999_999 and SHA256.fullmatch(catalog["sourceSha256"]), "目录的发行或摘要无效")
    require(KNOWLEDGE_ID.fullmatch(args.module) and len(args.module) <= 191
            and any(module["key"] == args.module for module in catalog["modules"]), "目录清单缺少要对账的模块")
    manifest, manifest_sha = read_document(args.resources)
    require(manifest_sha == args.resources_sha256, "素材清单与登记摘要不符")
    assets = assets_for_release(manifest, sequence)
    fetch = gateway_reader(args.gateway)
    module = json.loads(fetch(f"/api/v2/catalog/releases/{sequence}/modules/{args.module}", "application/json", 64 * 1024))
    require(module["sequence"] == sequence and module["sourceSha256"] == catalog["sourceSha256"]
            and module["moduleKey"] == args.module, "MySQL 目录与登记发行不一致")
    search = projection("projection-reconciliation", "check", args.catalog)
    require(search["sequence"] == sequence and search["sourceSha256"] == catalog["sourceSha256"]
            and search["indexed"] == search["matched"] == search["expected"] == len(catalog["modules"]),
            "Elasticsearch 目录数量或来源不一致")
    graph = projection("graph-projection", "status", args.graph)
    require(graph["sequence"] == sequence and all(graph[key] is True for key in ("markerMatches", "nodesMatch", "edgesMatch")),
            "Neo4j 与登记图谱不一致")
    pictures = []
    for asset in assets:
        path = (f"/api/v2/resources/reference/releases/{sequence}/knowledge/{asset['knowledgeId']}/"
                f"{asset['version']}/images/{asset['assetId']}")
        data = fetch(path, "image/png", MAX_ASSET_BYTES)
        require(sha256(data).hexdigest() == asset["sha256"], "在线素材内容与登记摘要不符")
        pictures.append({"assetId": asset["assetId"], "sha256": asset["sha256"], "bytes": len(data)})
    return {"sequence": sequence, "catalog": {"moduleKey": args.module, "sourceSha256": catalog["sourceSha256"]},
            "search": search, "graph": graph, "resourceManifestSha256": manifest_sha, "resources": pictures}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--catalog", type=Path, required=True)
    parser.add_argument("--module", required=True)
    parser.add_argument("--graph", type=Path, required=True)
    parser.add_argument("--resources", type=Path, required=True)
    parser.add_argument("--resources-sha256", required=True)
    parser.add_argument("--gateway", default="http://127.0.0.1:18811")
    try:
        print(json.dumps(verify(parser.parse_args()), ensure_ascii=False, indent=2))
    except (ValueError, KeyError, TypeError, OSError, subprocess.TimeoutExpired) as error:
        print(f"参考发行对账失败 · {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
