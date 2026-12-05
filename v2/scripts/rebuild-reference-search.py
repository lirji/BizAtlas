"""Provision a new immutable reference search index and atomically advance its release alias."""

import argparse
from hashlib import sha256
from importlib import import_module
import json
import math
import os
import re
import secrets
import sys
from pathlib import Path
from urllib.error import HTTPError
from urllib.parse import urlsplit
from urllib.request import Request, build_opener

from reference_elasticsearch import Elasticsearch, NoRedirect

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
EMBEDDING_MODEL = "text-embedding-v4"
EMBEDDING_DIMENSIONS = 1024
EMBEDDING_BATCH_SIZE = 10
EMBEDDING_PATH = "/api/v1/services/embeddings/text-embedding/text-embedding"
EMBEDDING_PROFILE_VERSION = "query-document-v1"
EMBEDDING_PROFILE_FIELD = "embeddingProfileSha256"
EMBEDDING_VECTOR_FIELD = "embeddingVector"
EMBEDDING_HOSTS = {"dashscope.aliyuncs.com", "dashscope-intl.aliyuncs.com", "cn-hongkong.dashscope.aliyuncs.com"}
EMBEDDING_WORKSPACE_HOST = re.compile(
    r"[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.(?:cn-beijing|ap-southeast-1|cn-hongkong)\.maas\.aliyuncs\.com"
)


class BailianEmbedding:
    """许可的冻结目录可使用百炼文档向量，索引用配置摘要与查询端对账。"""

    def __init__(self, origin, api_key):
        parsed = urlsplit(origin)
        host = parsed.hostname or ""
        if (parsed.scheme != "https" or (host not in EMBEDDING_HOSTS and not EMBEDDING_WORKSPACE_HOST.fullmatch(host))
                or parsed.port not in (None, 443) or parsed.username is not None or parsed.password is not None
                or parsed.path not in ("", "/") or parsed.query or parsed.fragment
                or api_key and not re.fullmatch("[A-Za-z0-9._-]{8,512}", api_key)):
            raise ValueError("目录向量须使用百炼 HTTPS 区域端点和有效的 DASHSCOPE_API_KEY")

        canonical_origin = f"https://{host}"
        self.endpoint = canonical_origin + EMBEDDING_PATH
        self.api_key = api_key
        self.opener = build_opener(NoRedirect())
        self.input_tokens = 0
        self.usage_complete = True
        binding = "|".join(("dashscope", canonical_origin, EMBEDDING_MODEL,
                            str(EMBEDDING_DIMENSIONS), EMBEDDING_PROFILE_VERSION))
        self.profile_sha256 = sha256(binding.encode()).hexdigest()

    def embed(self, modules):
        if not self.api_key or not 1 <= len(modules) <= EMBEDDING_BATCH_SIZE:
            raise ValueError("生成目录向量须配置 DASHSCOPE_API_KEY 并遵循模型批次限制")
        texts = [module["title"] + "\n" + module["summary"] for module in modules]
        request = Request(self.endpoint, data=json.dumps({
            "model": EMBEDDING_MODEL,
            "input": {"texts": texts},
            "parameters": {"dimension": EMBEDDING_DIMENSIONS, "text_type": "document", "output_type": "dense"},
        }, ensure_ascii=False).encode(), headers={"Content-Type": "application/json",
                                                   "Authorization": "Bearer " + self.api_key})
        limit = 512 * 1024
        try:
            with self.opener.open(request, timeout=12) as response:
                data = response.read(limit + 1)
                if response.status != 200 or len(data) > limit:
                    raise ValueError("unexpected response")
            receipt = json.loads(data)
            rows = receipt["output"]["embeddings"]
            if not isinstance(rows, list) or len(rows) != len(modules):
                raise ValueError("unexpected vector count")
            by_index = {}
            for row in rows:
                index = row.get("index", row.get("text_index"))
                vector = row["embedding"]
                if (type(index) is not int or not 0 <= index < len(modules) or index in by_index
                        or type(row.get("text_index", index)) is not int or row.get("text_index", index) != index
                        or not isinstance(vector, list) or len(vector) != EMBEDDING_DIMENSIONS
                        or not all(type(value) in (float, int) and math.isfinite(value) for value in vector)):
                    raise ValueError("invalid embedding result")
                norm = sum(value * value for value in vector)
                if not math.isfinite(norm) or norm == 0:
                    raise ValueError("invalid embedding norm")
                by_index[index] = vector
            usage = receipt.get("usage")
            tokens = usage.get("total_tokens") if isinstance(usage, dict) else None
            if type(tokens) is int and tokens > 0:
                self.input_tokens += tokens
            else:
                self.usage_complete = False
            return [by_index[index] for index in range(len(modules))]
        except (OSError, KeyError, ValueError, AttributeError, TypeError, OverflowError) as failure:
            if isinstance(failure, HTTPError):
                failure.close()
            raise RuntimeError("百炼目录向量请求或回执校验失败，发行别名保留原值") from None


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
    batch_size = EMBEDDING_BATCH_SIZE if embedding else 250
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
                document.update({EMBEDDING_PROFILE_FIELD: embedding.profile_sha256, EMBEDDING_VECTOR_FIELD: vector})
            rows.append(document)
        payload = "".join(json.dumps(row, ensure_ascii=False) + "\n" for row in rows).encode()
        result = engine.send("POST", f"/{index}/_bulk", payload, ndjson=True)
        if result.get("errors") or len(result["items"]) * 2 != len(rows):
            raise RuntimeError("Bulk 有失败或未回执的条目，发行别名保留原值")


def verify_embedding_mapping(engine, index, embedding):
    """回退也验证向量空间，避免把 768 维历史索引推进到百炼别名。"""
    mapping = engine.send("GET", f"/{index}/_mapping")[index]["mappings"]
    field = mapping.get("properties", {}).get(EMBEDDING_VECTOR_FIELD, {})
    profile = mapping.get("_meta", {}).get(EMBEDDING_PROFILE_FIELD)
    if (field.get("type") != "dense_vector" or field.get("dims") != EMBEDDING_DIMENSIONS
            or field.get("similarity", "cosine") != "cosine" or field.get("index", True) is not True
            or profile is not None and profile != embedding.profile_sha256):
        raise RuntimeError("索引向量维度、相似度或模型配置不兼容，未切换别名")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    if sys.version_info < (3, 11):
        parser.error("索引重建需要 Python 3.11 或更新版本")
    parser.add_argument("snapshot", type=Path)
    parser.add_argument("--origin", required=True)
    parser.add_argument("--namespace", required=True)
    parser.add_argument("--restore-index")
    parser.add_argument("--daily-project", help="在已登记且处于受控窗口的日常项目内安装 R81 目录")
    parser.add_argument("--embedding-origin", help="明确授权的目录文本可使用指定的百炼 HTTPS 区域端点")
    options = parser.parse_args()
    if not re.fullmatch("[a-z0-9][a-z0-9-]{0,39}", options.namespace):
        parser.error("需要独立的索引命名空间")
    raw_snapshot = options.snapshot.read_bytes()
    sequence, sha, modules = validate_snapshot(json.loads(raw_snapshot))
    release = import_module("verify-reference-release")
    if (options.namespace == release.DAILY_NAMESPACE) != bool(options.daily_project):
        parser.error("daily 目录须显式绑定到日常项目")
    project = None
    if options.daily_project:
        if sequence != release.DAILY_RELEASE or options.embedding_origin:
            parser.error("日常切换只安装已冻结 R81 词法目录")
        project = release.ReferenceProject(options.daily_project, daily=True)
        project.require_rebuild_window(options.origin)
        project.verify_catalog_source(sha256(raw_snapshot).hexdigest())
    engine = Elasticsearch(options.origin)
    api_key = os.getenv("DASHSCOPE_API_KEY", "")
    if options.embedding_origin and options.restore_index is None and not api_key:
        parser.error("生成百炼目录向量须通过环境提供 DASHSCOPE_API_KEY")
    embedding = BailianEmbedding(options.embedding_origin, api_key) if options.embedding_origin else None
    alias = f"bizatlas-v2-{options.namespace}-reference-r{sequence}"
    index = options.restore_index or f"{alias}-{sha[:12]}-{secrets.token_hex(5)}"
    if not re.fullmatch(re.escape(alias) + "-" + re.escape(sha[:12]) + "-[a-f0-9]{10}", index):
        parser.error("回退索引必须属于当前命名空间和同一冻结发行")
    if options.restore_index is None:
        properties = dict(MAPPING["properties"])
        mapping = {**MAPPING, "properties": properties}
        if embedding:
            properties[EMBEDDING_PROFILE_FIELD] = {"type": "keyword"}
            properties[EMBEDDING_VECTOR_FIELD] = {"type": "dense_vector", "dims": EMBEDDING_DIMENSIONS, "index": True,
                                                  "similarity": "cosine", "index_options": {"type": "hnsw"}}
            mapping["_meta"] = {EMBEDDING_PROFILE_FIELD: embedding.profile_sha256}
        engine.send("PUT", f"/{index}", {"settings": {"number_of_shards": 1, "number_of_replicas": 0},
                                            "mappings": mapping})
        add_documents(engine, index, sequence, sha, modules, embedding)
        engine.send("POST", f"/{index}/_refresh")
    filters = [{"term": {"sequence": sequence}}, {"term": {"sourceSha256": sha}}]
    if embedding:
        verify_embedding_mapping(engine, index, embedding)
        filters.extend([{"term": {EMBEDDING_PROFILE_FIELD: embedding.profile_sha256}}, {"exists": {"field": EMBEDDING_VECTOR_FIELD}}])
    total = engine.send("GET", f"/{index}/_count")["count"]
    matched = engine.send("POST", f"/{index}/_count", {"query": {"bool": {"filter": filters}}})["count"]
    if total != len(modules) or matched != total:
        raise RuntimeError("索引发行、摘要或文档总数对账失败，未切换别名")
    # 只管理当前部署的精确别名。保留旧投影以支持复核和回退。
    current = engine.send("GET", f"/_alias/{alias}", missing=True)
    actions = [{"remove": {"index": previous, "alias": alias, "must_exist": True}} for previous in current]
    # 标记唯一写入目标，让同一空别名上的并发首次登记不能增加两个目标。
    actions.append({"add": {"index": index, "alias": alias, "is_write_index": True}})
    if project:
        project.require_rebuild_window(options.origin)
    receipt = engine.send("POST", "/_aliases", {"actions": actions})
    if not receipt.get("acknowledged") or receipt.get("errors"):
        raise RuntimeError("发行别名未确认切换")
    if project:
        live = engine.send("GET", f"/_alias/{alias}")
        if set(live) != {index} or engine.send("GET", f"/{alias}/_count")["count"] != total:
            raise RuntimeError("日常目录别名回读与已对账的索引不符")
    output = {"alias": alias, "index": index, "sequence": sequence, "documents": total,
              "sourceSha256": sha, "previousIndices": sorted(current)}
    if embedding:
        output[EMBEDDING_PROFILE_FIELD] = embedding.profile_sha256
        if options.restore_index is None:
            output["embeddingInputTokens"] = embedding.input_tokens if embedding.usage_complete else None
    print(json.dumps(output, ensure_ascii=False))


if __name__ == "__main__":
    main()
