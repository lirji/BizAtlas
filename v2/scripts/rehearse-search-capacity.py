"""Measure isolated Elasticsearch search for local growth or enterprise extension."""

import argparse
from importlib import import_module
import json
import math
import re
import runpy
import secrets
import time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from urllib.parse import urlsplit

SIZES = (5_000, 10_000, 50_000)
VERSIONS = 3
BATCH = 500
SEARCHES = 160
CONCURRENCY = 16
MAX_LOCAL_REFERENCE_ITEMS = 50_000

PROPERTIES = {
    "recordKey": {"type": "keyword"},
    "topic": {"type": "keyword"},
    "version": {"type": "integer"},
    "title": {"type": "text", "analyzer": "smartcn"},
    "summary": {"type": "text", "analyzer": "smartcn"},
}


def bulk(engine, index, seeds, size):
    rows = []
    for ordinal in range(size):
        template = seeds[ordinal % len(seeds)]
        record_key = f"fixture.knowledge.{ordinal + 1:06d}"
        for version in range(1, VERSIONS + 1):
            rows.append({"create": {"_id": f"{record_key}@{version}"}})
            rows.append({"recordKey": record_key, "topic": template["topic"], "version": version,
                         "title": template["title"], "summary": template["summary"]})
            if len(rows) >= BATCH * 2:
                flush(engine, index, rows)
                rows.clear()
    if rows:
        flush(engine, index, rows)


def flush(engine, index, rows):
    payload = "".join(json.dumps(row, ensure_ascii=False) + "\n" for row in rows).encode()
    response = engine.send("POST", f"/{index}/_bulk", payload, ndjson=True)
    if response["errors"] or len(response["items"]) != len(rows) // 2:
        raise RuntimeError("构拟知识索引批次未完整写入")


def benchmark(engine, reader, index, seeds, size, workers):
    started = time.monotonic()
    engine.send("PUT", f"/{index}", {"settings": {"number_of_shards": 1, "number_of_replicas": 0,
                                                  "refresh_interval": "-1"},
                                     "mappings": {"dynamic": "strict", "properties": PROPERTIES}})
    bulk(engine, index, seeds, size)
    engine.send("POST", f"/{index}/_refresh")
    count = reader.send("GET", f"/{index}/_count")["count"]
    distinct = reader.send("POST", f"/{index}/_count", {"query": {"term": {"version": VERSIONS}}})["count"]
    if count != size * VERSIONS or distinct != size:
        raise RuntimeError("容量测试知识项或历史修订数量不符")
    build_seconds = round(time.monotonic() - started, 2)

    def search(serial):
        lexeme = seeds[serial % len(seeds)]
        query = {"size": 10, "timeout": "2s", "_source": False, "fields": ["recordKey", "version"],
                 "sort": [{"_score": "desc"}, {"recordKey": "asc"}],
                 "query": {"bool": {"filter": [{"term": {"topic": lexeme["topic"]}},
                                                {"term": {"version": VERSIONS}}],
                                    "must": {"multi_match": {"query": lexeme["title"], "fields": ["title^3", "summary"]}}}}}
        before = time.monotonic()
        result = reader.send("POST", f"/{index}/_search?allow_partial_search_results=false", query)
        elapsed = (time.monotonic() - before) * 1000
        hits = result["hits"]["hits"]
        if result["timed_out"] or not hits or any(item["fields"]["version"] != [VERSIONS] for item in hits):
            raise RuntimeError("检索未返回一致的最新修订")
        return elapsed

    for sample in range(workers):
        search(sample)
    measured_at = time.monotonic()
    with ThreadPoolExecutor(max_workers=workers) as pool:
        samples = sorted(pool.map(search, range(SEARCHES)))
    duration = time.monotonic() - measured_at
    stats = engine.send("GET", f"/{index}/_stats/store")["indices"][index]["primaries"]
    node = next(iter(engine.send("GET", "/_nodes/_local/stats/jvm,process")["nodes"].values()))
    result = {"index": index, "syntheticKnowledgeItems": size, "versionRows": count, "historicalRows": count - size,
              "concurrency": workers, "requests": SEARCHES, "buildSeconds": build_seconds,
              "throughputPerSecond": round(SEARCHES / duration, 1), "indexBytes": stats["store"]["size_in_bytes"],
              "nodeJvmHeapUsedBytes": node["jvm"]["mem"]["heap_used_in_bytes"],
              "nodeCpuPercent": node["process"]["cpu"]["percent"]}
    result.update({f"p{p}Ms": round(samples[math.ceil(len(samples) * p / 100) - 1], 2) for p in (50, 95, 99)})
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("reference_snapshot", type=Path)
    parser.add_argument("--origin", required=True)
    parser.add_argument("--namespace", required=True)
    corpus = parser.add_mutually_exclusive_group()
    corpus.add_argument("--items", type=int, choices=SIZES, help="只构建指定企业扩展容量档，省略时运行全部三档")
    corpus.add_argument("--local-reference-items", type=int, metavar="COUNT",
                        help="使用已核对的真实发行成员数，分别构建同规模与 1.5 倍的构拟容量档")
    parser.add_argument("--workers", type=int)
    parser.add_argument("--compose-project", help="独立开窗时验证 Elasticsearch 回环端口属于指定候选")
    args = parser.parse_args()
    local = args.local_reference_items is not None
    workers = args.workers if args.workers is not None else (4 if local else CONCURRENCY)
    if local:
        reference_items = args.local_reference_items
        if not (2 <= reference_items <= MAX_LOCAL_REFERENCE_ITEMS and args.compose_project and workers in (4, 8)):
            parser.error("本地容量需要已核对的真实成员数、独立项目名和 4 或 8 个客户端")
        sizes = (reference_items, (reference_items * 3 + 1) // 2)
        scope = {"acceptanceScope": "mac-docker-local", "referenceKnowledgeItems": reference_items}
    else:
        if workers not in (10, 16, 20, 50):
            parser.error("企业扩展容量要求 10、16、20 或 50 个客户端")
        sizes = (args.items,) if args.items else SIZES
        scope = {"acceptanceScope": "enterprise-extension"}
    origin = urlsplit(args.origin)
    if (origin.scheme != "http" or origin.hostname != "127.0.0.1" or not origin.port
            or not re.fullmatch(r"capacity-[a-z0-9-]{1,22}", args.namespace)):
        parser.error("容量演练仅接受回环地址和 capacity- 命名空间")
    if args.compose_project:
        load = import_module("rehearse-linux-load")
        if not load.PROJECT.fullmatch(args.compose_project):
            parser.error("容量窗口必须属于 BizAtlas V2 独立验收项目")
        identities = load.resources.docker("ps", "-q", "--filter", f"label=com.docker.compose.project={args.compose_project}",
                                           "--filter", "label=com.docker.compose.service=elasticsearch").splitlines()
        load.binding("elasticsearch", args.origin, args.compose_project, {"elasticsearch": identities})
    helper = runpy.run_path(str(Path(__file__).with_name("rebuild-reference-search.py")))
    sequence, sha, modules = helper["validate_snapshot"](json.loads(args.reference_snapshot.read_bytes()))
    engine = helper["Elasticsearch"](args.origin)
    reader = helper["Elasticsearch"](args.origin)
    run = secrets.token_hex(4)
    names = [f"bizatlas-v2-{args.namespace}-r{sequence}-{size}-{run}" for size in sizes]
    key = engine.send("POST", "/_security/api_key", {"name": f"{args.namespace}-{run}", "expiration": "2h",
        "role_descriptors": {"capacity": {"indices": [{"names": names, "privileges": ["read"]}]}}})
    reader.authorization = "ApiKey " + key["encoded"]
    try:
        for index, size in zip(names, sizes, strict=True):
            result = benchmark(engine, reader, index, modules, size, workers)
            print(json.dumps({"referenceSha256": sha, "composeProject": args.compose_project, **scope, **result},
                             ensure_ascii=False), flush=True)
    finally:
        engine.send("DELETE", "/_security/api_key", {"ids": [key["id"]]})


if __name__ == "__main__":
    main()
