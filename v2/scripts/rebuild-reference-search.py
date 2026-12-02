"""Provision a new immutable reference search index and atomically advance its release alias."""

import argparse
import base64
import json
import math
import os
import re
import secrets
from pathlib import Path
from urllib.error import HTTPError
from urllib.parse import urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener, urlopen

MAPPING = {
    "dynamic": "strict",
    "properties": {
        "sequence": {"type": "integer"},
        "sourceSha256": {"type": "keyword"},
        "topic": {"type": "keyword"},
        "moduleKey": {"type": "keyword"},
        "title": {"type": "text", "analyzer": "smartcn"},
        "summary": {"type": "text", "analyzer": "smartcn"},
    },
}
EMBEDDING_MODEL = "nomic-embed-text:latest"
EMBEDDING_DIMENSIONS = 768


class Elasticsearch:
    def __init__(self, origin):
        parsed = urlsplit(origin)
        if (not parsed.hostname or parsed.username or parsed.password or parsed.path not in ("", "/")
                or parsed.query or parsed.fragment
                or not (parsed.scheme == "https" or parsed.scheme == "http" and parsed.hostname == "127.0.0.1")):
            raise ValueError("Elasticsearch 管理入口必须使用 HTTPS 或回环 HTTP")
        self.origin = origin.rstrip("/")
        pair = os.environ["BIZATLAS_V2_ES_ADMIN_USER"] + ":" + os.environ["BIZATLAS_V2_ES_ADMIN_PASSWORD"]
        self.authorization = "Basic " + base64.b64encode(pair.encode()).decode()

    def send(self, method, path, body=None, *, ndjson=False, missing=False):
        data = body if ndjson else json.dumps(body).encode() if body is not None else None
        headers = {"Authorization": self.authorization, "Content-Type": "application/x-ndjson" if ndjson else "application/json"}
        request = Request(self.origin + path, method=method, data=data, headers=headers)
        try:
            with urlopen(request, timeout=30) as response:
                return json.load(response)
        except HTTPError as error:
            with error:
                if missing and error.code == 404:
                    return {}
                message = json.load(error).get("error", {})
                kind = message.get("type", "unknown") if isinstance(message, dict) else "unknown"
                raise RuntimeError(f"索引管理请求失败 {method} {path}: {error.code} {kind}") from None


class LocalEmbedding:
    def __init__(self, origin):
        parsed = urlsplit(origin)
        if (parsed.scheme != "http" or parsed.hostname != "127.0.0.1" or not parsed.port
                or parsed.username or parsed.password or parsed.path not in ("", "/") or parsed.query or parsed.fragment):
            raise ValueError("目录向量只使用有端口的回环 Ollama")

        class NoRedirect(HTTPRedirectHandler):
            def redirect_request(self, req, fp, code, msg, headers, newurl):
                return None

        self.origin = origin.rstrip("/")
        self.opener = build_opener(NoRedirect())
        models = self.request("/api/tags")["models"]
        self.digest = next((item["digest"] for item in models if item["name"] == EMBEDDING_MODEL), "")
        if not re.fullmatch("[a-f0-9]{64}", self.digest):
            raise RuntimeError("未安装参考检索的固定嵌入模型")

    def request(self, path, body=None):
        data = json.dumps(body, ensure_ascii=False).encode() if body is not None else None
        request = Request(self.origin + path, data=data, headers={"Content-Type": "application/json"})
        with self.opener.open(request, timeout=30) as response:
            data = response.read(512 * 1024 + 1)
        if len(data) > 512 * 1024:
            raise RuntimeError("本机嵌入响应超过索引批次预算")
        return json.loads(data)

    def embed(self, modules):
        texts = ["search_document: " + module["title"] + "\n" + module["summary"] for module in modules]
        result = self.request("/api/embed", {"model": EMBEDDING_MODEL, "input": texts, "truncate": False, "keep_alive": "25s"})
        vectors = result["embeddings"]
        if (len(vectors) != len(modules) or not all(
                len(vector) == EMBEDDING_DIMENSIONS and all(type(value) in (float, int) and math.isfinite(value) for value in vector)
                and any(value != 0 for value in vector) for vector in vectors)):
            raise RuntimeError("向量数量、维度或数值无效，发行别名保留原值")
        return vectors


def validate_snapshot(snapshot):
    sequence, sha, modules = snapshot["sequence"], snapshot["sourceSha256"], snapshot["modules"]
    if (type(sequence) is not int or sequence < 1 or not isinstance(sha, str)
            or not re.fullmatch("[a-f0-9]{64}", sha) or not isinstance(modules, list)
            or not modules or len(modules) > 10_000):
        raise ValueError("发行、摘要或模块数量无效")
    keys = set()
    for module in modules:
        key = module["key"]
        if (not re.fullmatch(r"module\.[a-z0-9.-]{1,110}", key) or key in keys
                or not key.startswith("module." + module["topic"] + ".")
                or not all(isinstance(value, str) and value.strip() and len(value) <= cap
                           for value, cap in ((module["topic"], 96), (module["title"], 180), (module["summary"], 1800)))):
            raise ValueError("模块字段或标识无效")
        keys.add(key)
    return sequence, sha, modules


def add_documents(engine, index, sequence, sha, modules, embedding=None):
    batch_size = 12 if embedding else 250
    for offset in range(0, len(modules), batch_size):
        rows = []
        batch = modules[offset:offset + batch_size]
        vectors = embedding.embed(batch) if embedding else [None] * len(batch)
        for module, vector in zip(batch, vectors, strict=True):
            key = module["key"]
            rows.append({"create": {"_id": key}})
            document = {**{field: module[field] for field in ("topic", "title", "summary")},
                        "moduleKey": key, "sequence": sequence, "sourceSha256": sha}
            if embedding:
                document.update(embeddingModelDigest=embedding.digest, embeddingVector=vector)
            rows.append(document)
        payload = "".join(json.dumps(row, ensure_ascii=False) + "\n" for row in rows).encode()
        result = engine.send("POST", f"/{index}/_bulk", payload, ndjson=True)
        if result.get("errors") or len(result["items"]) * 2 != len(rows):
            raise RuntimeError("Bulk 有失败或未回执的条目，发行别名保留原值")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("snapshot", type=Path)
    parser.add_argument("--origin", required=True)
    parser.add_argument("--namespace", required=True)
    parser.add_argument("--restore-index")
    parser.add_argument("--embedding-origin")
    options = parser.parse_args()
    if not re.fullmatch("[a-z0-9][a-z0-9-]{0,39}", options.namespace):
        parser.error("需要独立的索引命名空间")
    sequence, sha, modules = validate_snapshot(json.loads(options.snapshot.read_bytes()))
    engine = Elasticsearch(options.origin)
    embedding = LocalEmbedding(options.embedding_origin) if options.embedding_origin else None
    alias = f"bizatlas-v2-{options.namespace}-reference-r{sequence}"
    index = options.restore_index or f"{alias}-{sha[:12]}-{secrets.token_hex(5)}"
    if not re.fullmatch(re.escape(alias) + "-" + re.escape(sha[:12]) + "-[a-f0-9]{10}", index):
        parser.error("回退索引必须属于当前命名空间和同一冻结发行")
    if options.restore_index is None:
        properties = dict(MAPPING["properties"])
        if embedding:
            properties["embeddingModelDigest"] = {"type": "keyword"}
            properties["embeddingVector"] = {"type": "dense_vector", "dims": EMBEDDING_DIMENSIONS, "index": True,
                                              "similarity": "cosine", "index_options": {"type": "hnsw"}}
        engine.send("PUT", f"/{index}", {"settings": {"number_of_shards": 1, "number_of_replicas": 0},
                                            "mappings": {**MAPPING, "properties": properties}})
        add_documents(engine, index, sequence, sha, modules, embedding)
        engine.send("POST", f"/{index}/_refresh")
    filters = [{"term": {"sequence": sequence}}, {"term": {"sourceSha256": sha}}]
    if embedding:
        filters.extend([{"term": {"embeddingModelDigest": embedding.digest}}, {"exists": {"field": "embeddingVector"}}])
    total = engine.send("GET", f"/{index}/_count")["count"]
    matched = engine.send("POST", f"/{index}/_count", {"query": {"bool": {"filter": filters}}})["count"]
    if total != len(modules) or matched != total:
        raise RuntimeError("索引发行、摘要或文档总数对账失败，未切换别名")
    # 只管理当前部署的精确别名。保留旧投影以支持复核和回退。
    current = engine.send("GET", f"/_alias/{alias}", missing=True)
    actions = [{"remove": {"index": previous, "alias": alias, "must_exist": True}} for previous in current]
    # 标记唯一写入目标，让同一空别名上的并发首次登记不能增加两个目标。
    actions.append({"add": {"index": index, "alias": alias, "is_write_index": True}})
    receipt = engine.send("POST", "/_aliases", {"actions": actions})
    if not receipt.get("acknowledged") or receipt.get("errors"):
        raise RuntimeError("发行别名未确认切换")
    output = {"alias": alias, "index": index, "sequence": sequence, "documents": total,
              "sourceSha256": sha, "previousIndices": sorted(current)}
    if embedding:
        output["embeddingModelDigest"] = embedding.digest
    print(json.dumps(output, ensure_ascii=False))


if __name__ == "__main__":
    main()
