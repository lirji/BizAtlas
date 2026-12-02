"""Provision a new immutable reference search index and atomically advance its release alias."""

import argparse
import base64
import json
import os
import re
import secrets
from pathlib import Path
from urllib.error import HTTPError
from urllib.parse import urlsplit
from urllib.request import Request, urlopen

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


def add_documents(engine, index, sequence, sha, modules):
    for offset in range(0, len(modules), 250):
        rows = []
        for module in modules[offset:offset + 250]:
            key = module["key"]
            rows.append({"create": {"_id": key}})
            rows.append({**{field: module[field] for field in ("topic", "title", "summary")},
                         "moduleKey": key, "sequence": sequence, "sourceSha256": sha})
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
    options = parser.parse_args()
    if not re.fullmatch("[a-z0-9][a-z0-9-]{0,39}", options.namespace):
        parser.error("需要独立的索引命名空间")
    sequence, sha, modules = validate_snapshot(json.loads(options.snapshot.read_bytes()))
    engine = Elasticsearch(options.origin)
    alias = f"bizatlas-v2-{options.namespace}-reference-r{sequence}"
    index = options.restore_index or f"{alias}-{sha[:12]}-{secrets.token_hex(5)}"
    if not re.fullmatch(re.escape(alias) + "-" + re.escape(sha[:12]) + "-[a-f0-9]{10}", index):
        parser.error("回退索引必须属于当前命名空间和同一冻结发行")
    if options.restore_index is None:
        engine.send("PUT", f"/{index}", {"settings": {"number_of_shards": 1, "number_of_replicas": 0}, "mappings": MAPPING})
        add_documents(engine, index, sequence, sha, modules)
        engine.send("POST", f"/{index}/_refresh")
    filters = [{"term": {"sequence": sequence}}, {"term": {"sourceSha256": sha}}]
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
    print(json.dumps({"alias": alias, "index": index, "sequence": sequence, "documents": total,
                      "sourceSha256": sha, "previousIndices": sorted(current)}, ensure_ascii=False))


if __name__ == "__main__":
    main()
