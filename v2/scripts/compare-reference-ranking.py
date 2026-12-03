"""Compare Lucene and Elasticsearch on the same immutable, verified reference snapshot."""

import argparse
import hashlib
import json
import math
import os
import re
import resource
import subprocess
import sys
import time
from pathlib import Path
from runpy import run_path
from urllib.parse import urlsplit
from urllib.request import ProxyHandler, Request, build_opener

from reference_elasticsearch import NoRedirect
from reference_ranking_diagnostics import diagnose, metrics, reciprocal_rank_fusion


EXPERIMENT = "bizatlas.v2.search.ReferenceLuceneExperiment"
ALIAS = re.compile(r"bizatlas-v2-reference-sandbox-[a-z0-9][a-z0-9-]{0,23}-r([1-9][0-9]{0,8})")
API_KEY = re.compile(r"[A-Za-z0-9+/=]{1,512}")
PAGE_SIZE = 50
MAX_RESPONSE_BYTES = 8 * 1024 * 1024
MAX_SNAPSHOT_BYTES = 64 * 1024 * 1024
RESULTS = 6
DIAGNOSTIC_DEPTH = 75


def es_request(origin, index, key):
    opener = build_opener(ProxyHandler({}), NoRedirect())

    def send(path, body):
        request = Request(f"{origin}/{index}{path}", data=json.dumps(body).encode(),
                          headers={"Authorization": "ApiKey " + key, "Content-Type": "application/json"})
        with opener.open(request, timeout=15) as response:
            raw = response.read(MAX_RESPONSE_BYTES + 1)
        if len(raw) > MAX_RESPONSE_BYTES:
            raise ValueError("Elasticsearch 回执超出读取预算")
        return json.loads(raw)

    return send


def es_search(origin, index, key):
    send = es_request(origin, index, key)

    def search(query):
        reply = send("/_search?allow_partial_search_results=false&allow_no_indices=false", query)
        if reply["timed_out"] or reply["_shards"]["failed"] or reply["_shards"]["skipped"]:
            raise ValueError("Elasticsearch 回执未覆盖完整快照")
        return reply["hits"]["hits"]

    return search


def snapshot(search, receipt):
    query = {"size": PAGE_SIZE, "sort": [{"knowledgeId": "asc"}], "track_total_hits": False}
    documents = []
    digest = hashlib.sha256()
    total_bytes = 0
    previous = ""
    while page := search(query):
        if len(page) > PAGE_SIZE or len(documents) + len(page) > receipt["documents"]:
            raise ValueError("全文索引条数超出发行回执")
        for hit in page:
            source = hit["_source"]
            key = source["knowledgeId"]
            if (hit["_index"] != receipt["index"] or hit["sort"] != [key] or key <= previous
                    or source["sequence"] != receipt["sequence"] or source["policyEpoch"] != receipt["policyEpoch"]
                    or source["workspace"] != "reference"):
                raise ValueError("全文索引与已核发行、策略修订或排序不一致")
            previous = key
            canonical = json.dumps(source, sort_keys=True, ensure_ascii=False, separators=(",", ":")).encode() + b"\n"
            total_bytes += len(canonical)
            if total_bytes > MAX_SNAPSHOT_BYTES:
                raise ValueError("全文快照超出离线实验读取预算")
            digest.update(canonical)
            documents.append({field: source[field] for field in ("knowledgeId", "version", "title", "indexedText")})
        query["search_after"] = [previous]
    if len(documents) != receipt["documents"] or digest.hexdigest() != receipt["contentSha256"]:
        raise ValueError("实际全文的条数或 SHA-256 与安装回执不一致")
    return documents


def elastic_query(text):
    return {"multi_match": {"query": text, "fields": ["title^3", "indexedText"]}}


def elastic_ranking(search, text, depth=RESULTS):
    started = time.monotonic()
    hits = search({"size": depth, "timeout": "2s", "track_total_hits": False, "_source": False,
                   "fields": ["knowledgeId", "version"],
                   "sort": [{"_score": "desc"}, {"knowledgeId": "asc"}, {"version": "desc"}],
                   "query": elastic_query(text)})
    references = [f'{hit["fields"]["knowledgeId"][0]}@{hit["fields"]["version"][0]}' for hit in hits]
    return {"references": references, "millis": round((time.monotonic() - started) * 1000, 3)}


def score(ranking, expected):
    references = ranking["references"]
    matching = [index for index, ref in enumerate(references, 1) if ref in expected]
    return {**ranking, "firstEvidenceRank": next(iter(matching), None), "evidenceAt4": sum(rank <= 4 for rank in matching)}


def compare(search, documents, examples, classpath, *, diagnostic_request=None, sequence=None, passages=False, depth=RESULTS):
    queries = [{"id": identifier, "text": text} for identifier, text, _ in examples]
    payload = json.dumps({"documents": documents, "queries": queries}, ensure_ascii=False).encode()
    command = ["java", "-cp", classpath, EXPERIMENT, str(depth)]
    if passages:
        command.append("passages")
    raw = subprocess.run(command, input=payload, capture_output=True, check=True, timeout=180)
    lucene = json.loads(raw.stdout)
    cards = {f'{card["knowledgeId"]}@{card["version"]}' for card in documents}
    precise = {ref.split("@", 1)[0]: ref for ref in cards}
    rows = []
    for (identifier, text, evidence), local in zip(examples, lucene, strict=True):
        expected = {precise.get(ref, ref) for ref in evidence}
        if local["id"] != identifier or (not diagnostic_request and not expected <= cards):
            raise ValueError("题目或预定证据与已核的精确发行不一致")
        ranks = {"elasticBm25": elastic_ranking(search, text, depth), **local["rankings"]}
        if passages:
            ranks["elasticPassageRrf"] = reciprocal_rank_fusion(ranks["elasticBm25"], ranks["lucenePassageCjk"], depth)
        for ranking in ranks.values():
            refs = ranking["references"]
            if len(refs) > depth or len(set(refs)) != len(refs) or not set(refs) <= cards:
                raise ValueError("检索返回了重复引用或快照外证据")
        scored = {name: {**score(ranking, expected), "metrics": metrics(ranking["references"], expected, depth)}
                  for name, ranking in ranks.items()}
        row = {"id": identifier, "expected": sorted(expected), "luceneTokens": local["tokens"], "rankings": scored}
        if diagnostic_request:
            row["diagnostics"] = diagnose(diagnostic_request, sequence, elastic_query(text), text,
                                          expected, cards, scored, depth)
        rows.append(row)
    return rows


def summarize(rows):
    summary = {}
    for name in rows[0]["rankings"]:
        ranks = [row["rankings"][name]["firstEvidenceRank"] for row in rows]
        engines = [row["rankings"][name] for row in rows]
        values = sorted(ranking["millis"] for ranking in engines)
        summary[name] = {"hitAt4": sum(rank is not None and rank <= 4 for rank in ranks),
                         "hitAt6": sum(rank is not None and rank <= 6 for rank in ranks),
                         "hitInWindow": sum(rank is not None for rank in ranks),
                         "p95Millis": values[math.ceil(len(values) * .95) - 1],
                         "averages": {cutoff: {metric: round(sum(ranking["metrics"][cutoff][metric]
                                        for ranking in engines) / len(engines), 6)
                                              for metric in ("recall", "reciprocalRank", "ndcg")}
                                      for cutoff in engines[0]["metrics"]}}
    return summary


def attach_history(result, source, *, v1=False):
    if source is None:
        return
    receipt = json.loads(source.read_bytes())
    if v1:
        receipt = receipt.get("fixedCandidate", receipt)
    if (receipt.get("sequence", receipt.get("release")) != result["sequence"]
            or receipt.get("corpusSha256", receipt.get("corpusSHA256")) != result["corpusSha256"]):
        raise ValueError("历史回执未绑定同一发行和题集")
    cases = {row["id"]: row for row in receipt["cases"]}
    if len(cases) != len(receipt["cases"]) or cases.keys() != {row["id"] for row in result["cases"]}:
        raise ValueError("历史回执题目不完整或重复")
    for row in result["cases"]:
        old = cases[row["id"]]
        expected = set(row["expected"])
        if v1:
            row["historicalV1"] = {**score({"references": old["refs"], "millis": old["millis"]}, expected),
                                   "metrics": metrics(old["refs"], expected, RESULTS)}
        else:
            row["historicalAssistant"] = {field: old[field] for field in
                ("retrieved", "selected", "searchHttp", "answerHttp", "status", "answerMillis")}
            row["historicalAssistant"]["selectedExactEvidence"] = sorted(expected.intersection(old["selected"]))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--origin", required=True)
    parser.add_argument("--receipt", type=Path, required=True)
    parser.add_argument("--corpus", type=Path, required=True)
    parser.add_argument("--classpath", required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--diagnose", action="store_true", help="逐题核对前 75 候选、索引词项和匹配解释")
    parser.add_argument("--passage-ranking", action="store_true", help="追加 Lucene CJK 重叠段落召回对照")
    parser.add_argument("--candidate-depth", type=int, choices=(6, 25, 75), default=RESULTS,
                        help="候选窗口，可独立于逐查询诊断用于批量评估")
    parser.add_argument("--v1-receipt", type=Path)
    parser.add_argument("--answer-receipt", type=Path)
    args = parser.parse_args()
    parsed = urlsplit(args.origin)
    if (parsed.scheme != "http" or parsed.hostname != "127.0.0.1" or not parsed.port
            or parsed.username or parsed.password or parsed.path not in ("", "/") or parsed.query or parsed.fragment):
        parser.error("只允许从明确的回环 Elasticsearch 读取隔离全文索引")
    receipt = json.loads(args.receipt.read_bytes())
    match = ALIAS.fullmatch(receipt["alias"])
    sequence = receipt["sequence"]
    key = os.environ.get("BIZATLAS_V2_RANKING_ES_API_KEY", "")
    if (not API_KEY.fullmatch(key) or not match or int(match.group(1)) != sequence
            or not re.fullmatch(re.escape(receipt["alias"]) + r"-[a-f0-9]{12}", receipt["index"])
            or not 1 <= receipt["documents"] <= 50_000 or not re.fullmatch(r"[a-f0-9]{64}", receipt["contentSha256"])):
        parser.error("需要只读密钥和已核对的隔离全文索引安装回执")
    # 复用在线评估的题集读取，评分用的预定证据不传入检索引擎。
    read_cases = run_path(str(Path(__file__).with_name("evaluate-reference-answers.py")))["cases"]
    examples = read_cases(args.corpus, sequence)
    if (not examples or len({identifier for identifier, _, _ in examples}) != len(examples)
            or any(not 1 <= len(text) <= 128 or not evidence for _, text, evidence in examples)):
        parser.error("题集需要满足参考检索的长度和预定证据契约")
    depth = DIAGNOSTIC_DEPTH if args.diagnose else args.candidate_depth
    groups = {}
    if args.corpus.suffix == ".json":
        groups = {row["id"]: row["category"] for row in json.loads(args.corpus.read_bytes())
                  if row["release"] == sequence and row.get("category")}
        if groups and len(groups) != len(examples):
            parser.error("分类题集中的本次发行题目均需登记类别")
    # 使用安装回执里的具体索引，避免评估过程中别名指向另一次重建。
    search = es_search(args.origin.rstrip("/"), receipt["index"], key)
    started = time.monotonic()
    documents = snapshot(search, receipt)
    diagnostic_request = es_request(args.origin.rstrip("/"), receipt["index"], key) if args.diagnose else None
    rows = compare(search, documents, examples, args.classpath, depth=depth,
                   diagnostic_request=diagnostic_request, sequence=sequence, passages=args.passage_ranking)
    summary = summarize(rows)
    result = {"sequence": sequence, "documents": len(documents), "contentSha256": receipt["contentSha256"],
              "corpusSha256": hashlib.sha256(args.corpus.read_bytes()).hexdigest(),
              "total": len(rows), "candidateDepth": depth,
              "summary": summary, "cases": rows}
    if groups:
        for row in rows:
            row["category"] = groups[row["id"]]
        result["byCategory"] = {category: {"total": len(group), "summary": summarize(group)}
                                for category in sorted(set(groups.values()))
                                for group in [[row for row in rows if row["category"] == category]]}
    attach_history(result, args.v1_receipt, v1=True)
    attach_history(result, args.answer_receipt)
    usage = resource.getrusage(resource.RUSAGE_SELF)
    java = resource.getrusage(resource.RUSAGE_CHILDREN)
    rss_factor = 1 if sys.platform == "darwin" else 1024
    result["localEvaluatorResources"] = {"elapsedSeconds": round(time.monotonic() - started, 3),
        "pythonCpuSeconds": round(usage.ru_utime + usage.ru_stime, 3), "pythonMaxRssBytes": usage.ru_maxrss * rss_factor,
        "childCpuSeconds": round(java.ru_utime + java.ru_stime, 3), "childMaxRssBytes": java.ru_maxrss * rss_factor}
    with args.output.open("x", encoding="utf-8") as sink:
        sink.write(json.dumps(result, ensure_ascii=False, indent=2) + "\n")
    print(json.dumps({key: value for key, value in result.items() if key != "cases"}, ensure_ascii=False))


if __name__ == "__main__":
    main()
