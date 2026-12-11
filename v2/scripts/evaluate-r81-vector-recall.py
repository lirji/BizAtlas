"""Compare frozen R81 lexical, structured vector and RRF ranks with stored query receipts."""

import argparse
from hashlib import sha256
from importlib import import_module
import json
import os
from pathlib import Path
import re
from time import monotonic
from urllib.parse import urlsplit

from reference_ranking_diagnostics import reciprocal_rank_fusion


lexical = import_module("evaluate-r81-lexical-ablation")
semantic = import_module("rebuild-semantic-knowledge")
development = lexical.development
ranking = lexical.ranking
RELEASE = 81
VECTOR_WINDOW = 48
SECTION_CHUNK_WINDOW = VECTOR_WINDOW * 4
LEXICAL_WINDOW = 75
VECTOR_INDEX = re.compile(r"bizatlas-v2-semantic-[a-z0-9-]{1,24}-r81-([a-f0-9]{16})-[a-f0-9]{12}")
VECTOR_FIELDS = ("knowledgeId", "version", "sequence", "policyEpoch", "profileSha256")


def vector_context(lexical_receipt, vector_receipt):
    profile = vector_receipt["profileSha256"]
    index = VECTOR_INDEX.fullmatch(vector_receipt["index"])
    if (vector_receipt["state"] != "verified" or not index or not lexical.SHA256.fullmatch(profile)
            or index.group(1) != profile[:16]
            or (lexical_receipt["sequence"], vector_receipt["sequence"]) != (RELEASE, RELEASE)
            or vector_receipt["policyEpoch"] != lexical_receipt["policyEpoch"]
            or type(vector_receipt["dimensions"]) is not int or not 1 <= vector_receipt["dimensions"] <= 3072
            or type(vector_receipt["chunks"]) is not int or not 1 <= vector_receipt["chunks"] <= 50_000):
        raise ValueError("全文和语义候选必须是同一期冻结的 R81 精确发行、授权修订与有效模型空间")
    return {"workspace": lexical.WORKSPACE, "sequence": RELEASE, "policyEpoch": vector_receipt["policyEpoch"],
            "profileSha256": profile}


def hits_to_refs(hits, context, valid, index):
    refs = []
    for hit in hits:
        fields = hit["fields"]
        ref = f'{fields["knowledgeId"][0]}@{fields["version"][0]}'
        if (hit["_index"] != index or ref not in valid
                or any(fields[key] != [context[key]] for key in ("sequence", "policyEpoch", "profileSha256"))):
            raise ValueError("向量结果包含非冻结发行、权限修订、配置或引用")
        refs.append(ref)
    return refs


def filters(context):
    return [{"term": {field: value}} for field, value in context.items()] + [{"exists": {"field": "vector"}}]


def indexed_members(fetch, context, valid, index, count):
    query = {"size": 256, "_source": False, "track_total_hits": False, "fields": VECTOR_FIELDS,
             "sort": [{"knowledgeId": "asc"}, {"version": "asc"}, {"ordinal": "asc"}],
             "query": {"bool": {"filter": filters(context)}}}
    members = set()
    seen = set()
    locators = set()
    while page := fetch(query):
        members.update(hits_to_refs(page, context, valid, index))
        for hit in page:
            locator = tuple(hit["sort"])
            if len(locator) != 3 or locator in locators or hit["_id"] in seen or len(seen) == count:
                raise ValueError("语义物理快照出现重复记录或超出安装回执")
            seen.add(hit["_id"])
            locators.add(locator)
        query["search_after"] = page[-1]["sort"]
    if len(seen) != count:
        raise ValueError("语义物理快照实际向量数量与安装回执不一致")
    return members


def load_vectors(path, cases, context, dimensions):
    by_id = {case["id"]: case for case in cases}
    results = {}
    for line in path.read_bytes().splitlines():
        row = json.loads(line)
        identifier = row["id"]
        case = by_id.get(identifier)
        if (case is None or not case["evidence"] or identifier in results or row["sequence"] != RELEASE
                or row["profileSha256"] != context["profileSha256"]):
            raise ValueError("查询向量回执不属于本轮精确有据题、发行及模型空间")
        text = case["question"].encode("utf-8")
        if (row["querySha256"] != sha256(text).hexdigest() or type(row["inputTokens"]) is not int
                or not 1 <= row["inputTokens"] <= len(text) or type(row["providerMillis"]) is not int
                or row["providerMillis"] < 0):
            raise ValueError("查询逐字摘要、供应商用量或耗时不符合本次配置")
        semantic.check_vector(row["vector"], dimensions)
        results[identifier] = row
    return results


def vector_ranking(fetch, vector, context, valid, index):
    body = {"size": SECTION_CHUNK_WINDOW, "timeout": "700ms", "_source": False, "track_total_hits": False,
            "fields": VECTOR_FIELDS,
            "knn": {"field": "vector", "query_vector": vector, "k": SECTION_CHUNK_WINDOW,
                    "num_candidates": SECTION_CHUNK_WINDOW * 4, "filter": filters(context)}}
    start = monotonic()
    hits = fetch(body)
    refs = hits_to_refs(hits, context, valid, index)
    return {"references": list(dict.fromkeys(refs))[:VECTOR_WINDOW], "millis": round((monotonic() - start) * 1000, 3)}


def evaluate(cases, read_lexical, read_vector, query_vectors, context, members, valid, index):
    modes = {mode: [] for mode in ("bm25", "normalizedCoverage", "vector", "bm25HybridRrf", "hybridRrf")}
    coverage = []
    for case in cases:
        query = case["question"]
        expected = case["evidence"]
        runs = {}
        for profile in lexical.PROFILES[::2]:
            refs, millis = lexical.measure(read_lexical, lexical.search_body(query, profile, LEXICAL_WINDOW))
            if len(set(refs)) != len(refs) or not set(refs) <= valid:
                raise ValueError("词法路径出现重复引用或快照外成员")
            runs[profile] = {"references": refs, "millis": millis, "status": "MEASURED"}
        lookup = query_vectors.get(case["id"])
        if lookup is not None:
            result = vector_ranking(read_vector, lookup["vector"], context, valid, index)
            runs["vector"] = {**result, "status": "MEASURED"}
            runs["bm25HybridRrf"] = {**reciprocal_rank_fusion(runs["bm25"], result, LEXICAL_WINDOW),
                                     "status": "MEASURED"}
            runs["hybridRrf"] = {**reciprocal_rank_fusion(runs["normalizedCoverage"], result, LEXICAL_WINDOW),
                                 "status": "MEASURED"}
        else:
            state = "QUERY_VECTOR_UNAVAILABLE" if expected else "INSUFFICIENT_EVIDENCE_LOCAL_ONLY"
            runs["vector"] = {"references": [], "millis": None, "status": state}
            runs["bm25HybridRrf"] = {**runs["bm25"], "status": "LEXICAL_FALLBACK"}
            runs["hybridRrf"] = {**runs["normalizedCoverage"], "status": "LEXICAL_FALLBACK"}
        coverage.append({"id": case["id"], "expectedEvidence": len(expected),
                         "expectedWithVectors": [ref for ref in expected if ref in members],
                         "expectedWithoutVectors": [ref for ref in expected if ref not in members],
                         "queryVectorReceived": lookup is not None,
                         "reportedQueryInputTokens": lookup["inputTokens"] if lookup else None,
                         "queryProviderMillis": lookup["providerMillis"] if lookup else None})
        for mode, result in runs.items():
            modes[mode].append({"id": case["id"], "status": result["status"], "millis": result["millis"],
                                "ranks": lexical.global_search.evidence_ranks(expected, result["references"])})
    return {"variants": {mode: {**development.ranking_metrics(rows),
                                "p95SearchMillis": development.p95([row["millis"] for row in rows if row["millis"] is not None]),
                                "measured": sum(row["status"] == "MEASURED" for row in rows), "rows": rows}
                         for mode, rows in modes.items()}, "coverageByCase": coverage}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--origin", required=True)
    parser.add_argument("--snapshot-receipt", required=True, type=Path)
    parser.add_argument("--semantic-receipt", required=True, type=Path)
    parser.add_argument("--query-results", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    origin = urlsplit(args.origin)
    if (origin.scheme != "http" or origin.hostname != "127.0.0.1" or not origin.port or origin.path not in ("", "/")
            or origin.username or origin.password or origin.query or origin.fragment):
        parser.error("只接受隔离 Elasticsearch 的回环 HTTP 地址")
    try:
        baseline = json.loads(args.snapshot_receipt.read_bytes())
        candidate = json.loads(args.semantic_receipt.read_bytes())
        context = vector_context(baseline, candidate)
        key = os.environ.get("BIZATLAS_V2_SEARCH_PUBLICATION_READ_API_KEY", "")
        alias = baseline["alias"]
        if not ranking.ALIAS.fullmatch(alias) or not ranking.API_KEY.fullmatch(key):
            raise ValueError("必须用隔离索引的同一只读身份")
        origin = args.origin.rstrip("/")
        search_lexical = ranking.es_search(origin, alias, key)

        def read_lexical(query):
            hits = search_lexical(query)
            if any(hit["_index"] != baseline["index"] for hit in hits):
                raise ValueError("词法别名返回了与冻结回执不同的物理索引")
            return hits

        read_vector = ranking.es_search(origin, candidate["index"], key)
        valid = {f'{doc["knowledgeId"]}@{doc["version"]}' for doc in ranking.snapshot(read_lexical, baseline)}
        members = indexed_members(read_vector, context, valid, candidate["index"], candidate["chunks"])
        dev_cases, dev_digest = development.load_cases(development.DEFAULT_CORPUS)
        frozen_cases, frozen_digest = lexical.global_search.load_cases(lexical.global_search.CORPORA["independentR81"])
        queries = load_vectors(args.query_results, [*dev_cases, *frozen_cases], context, candidate["dimensions"])
        report = {"scope": "ISOLATED_ELASTICSEARCH_ONLY", "context": context,
                  "contentSha256": baseline["contentSha256"], "releaseCards": len(valid),
                  "hybridLexical": ["bm25", "normalizedCoverage"], "lexicalWindow": LEXICAL_WINDOW,
                  "vectorWindow": VECTOR_WINDOW, "vectorChunkWindow": SECTION_CHUNK_WINDOW,
                  "installedVectorCards": len(members), "installedChunks": candidate["chunks"],
                  "queryVectors": len(queries), "queryInputTokens": sum(row["inputTokens"] for row in queries.values()),
                  "queryResultsSha256": sha256(args.query_results.read_bytes()).hexdigest(),
                  "corpora": {name: {"corpusSha256": digest, **evaluate(cases, read_lexical, read_vector, queries,
                                                                       context, members, valid, candidate["index"])}
                              for name, cases, digest in (("development", dev_cases, dev_digest),
                                                          ("historicalFrozen", frozen_cases, frozen_digest))}}
        development.save(args.output, report)
    except (ValueError, KeyError, TypeError, OSError) as invalid:
        parser.error(str(invalid))


if __name__ == "__main__":
    main()
