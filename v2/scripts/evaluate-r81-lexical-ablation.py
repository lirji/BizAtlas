"""Compare the two optional lexical rankings against the same verified R81 index."""

import argparse
from hashlib import sha256
from importlib import import_module
import json
from pathlib import Path
import os
import re
from statistics import median
from time import monotonic
import unicodedata
from urllib.parse import quote, urlsplit


development = import_module("evaluate-ai-development")
ranking = import_module("compare-reference-ranking")
global_search = import_module("verify-global-search")

RELEASE = 81
DEPTH = 100
PROFILES = ("bm25", "coverage", "normalizedCoverage")
MODE_CORPUS = ("development", "applicationR81", "independentR81")
SHA256 = re.compile(r"[0-9a-f]{64}")
CHUNK_STATES = frozenset({"pending", "excluded"})
WORKSPACE = "reference"
FIELDS = ["title^3", "indexedText"]
INACTIVE_STATES = ["WITHDRAWN", "BATCH_RETIRED", "BATCH_PUBLISHED", "BATCH_STAGED", "BATCH_DOCUMENT"]


def search_body(question, profile, depth=DEPTH):
    # 保留原问题负责召回。与 Search 一样，归一化只用于可选的跨字段奖励。
    match = {"query": question, "fields": FIELDS}
    criteria = {"filter": [{"term": {"workspace": WORKSPACE}}, {"term": {"sequence": RELEASE}}],
                "must": {"multi_match": match}, "must_not": {"terms": {"state": INACTIVE_STATES}}}
    if profile != "bm25":
        text = question
        if profile == "normalizedCoverage":
            text = re.sub(r"^[\s?!,。;]+|[\s?!,。;]+$", "", unicodedata.normalize("NFKC", question)) or question
        criteria["should"] = [{"multi_match": {"query": text, "fields": FIELDS, "type": "cross_fields",
                                                "minimum_should_match": minimum, "boost": boost}}
                              for minimum, boost in (("2<35%", 2), ("2<60%", 1))]
    return {"size": depth, "timeout": "2s", "track_total_hits": False, "_source": False,
            "fields": ["knowledgeId", "version"], "sort": [{"_score": "desc"}, {"knowledgeId": "asc"}, {"version": "desc"}],
            "query": {"bool": criteria}}


def measure(search, body):
    start = monotonic()
    hits = search(body)
    millis = round((monotonic() - start) * 1000, 3)
    references = [f'{hit["fields"]["knowledgeId"][0]}@{hit["fields"]["version"][0]}' for hit in hits]
    return references, millis


def evidence_reason(rank, matched):
    if rank is None:
        return "BEYOND_WINDOW" if matched else "NO_LEXICAL_MATCH"
    if rank <= 4:
        return "TOP_FOUR"
    if rank <= 20:
        return "RANK_FIVE_TO_TWENTY"
    return "BELOW_TWENTY"


def expected_match(request, question, reference):
    stable_id, version = reference.rsplit("@", 1)
    document_id = quote(f"{RELEASE}~{stable_id}~{version}", safe="")
    answer = request("/_explain/" + document_id, {"query": search_body(question, "bm25")["query"]})
    if answer.get("_id") != f"{RELEASE}~{stable_id}~{version}":
        raise ValueError("预定证据的索引解释未绑定精确引用")
    return answer["matched"]


def evaluate(cases, valid, search, explain):
    rows = {profile: [] for profile in PROFILES}
    for profile in PROFILES:
        measure(search, search_body(cases[0]["question"], profile))
    for index, case in enumerate(cases):
        expected = case["evidence"]
        if case["release"] != RELEASE or not set(expected).issubset(valid):
            raise ValueError(f"{case['id']} 的预定证据不属于同一已核 R81 数据")
        order = PROFILES[index % len(PROFILES):] + PROFILES[:index % len(PROFILES)]
        runs = {}
        for profile in order:
            references, elapsed = measure(search, search_body(case["question"], profile))
            if len(set(references)) != len(references) or not set(references).issubset(valid):
                raise ValueError("搜索返回重复引用或索引快照以外的证据")
            runs[profile] = (global_search.evidence_ranks(expected, references), elapsed)
        # 三个变体的召回条件一致，任一变体有排名即可确认词项匹配。其余逐条解释原词法查询。
        matched = {reference: any(ranks[reference] is not None for ranks, _ in runs.values())
                   or expected_match(explain, case["question"], reference) for reference in expected}
        for profile, (ranks, elapsed) in runs.items():
            rows[profile].append({"id": case["id"], "ranks": ranks, "millis": elapsed,
                                  "failureStage": {ref: evidence_reason(rank, matched[ref]) for ref, rank in ranks.items()}})
    return {profile: {**development.ranking_metrics(values), "p50Millis": median([row["millis"] for row in values]),
                      "p95Millis": development.p95([row["millis"] for row in values]), "rows": values}
            for profile, values in rows.items()}


def vector_eligibility(raw, receipt, valid, cases):
    """登记该精确快照中哪些题受待审批分片限制，向量路径没有实测时不给零分。"""
    inventory = json.loads(raw)
    if (inventory["sequence"], inventory["policyEpoch"], inventory["inputSourceSha256"]) != (
            receipt["sequence"], receipt["policyEpoch"], receipt["contentSha256"]):
        raise ValueError("语义清单与冻结全文快照的发行、授权修订或摘要不一致")
    states = {state: set() for state in CHUNK_STATES}
    seen = set()
    for chunk in inventory["chunks"]:
        locator = chunk["locator"]
        ref, separator, ordinal = locator.partition("#")
        state = chunk["status"]
        if (not separator or not ordinal or re.fullmatch(r"0|[1-9][0-9]*", ordinal) is None or ref not in valid
                or locator in seen or state not in CHUNK_STATES or not SHA256.fullmatch(chunk["textSha256"])):
            raise ValueError("语义清单中出现快照外分片、重复定位或无效审阅状态")
        seen.add(locator)
        states[state].add(ref)
    counts = inventory["counts"]
    if (counts["cards"] != len(valid) or counts["candidateChunks"] != len(seen)
            or counts["pendingCards"] != len(states["pending"])
            or any(counts[key] != 0 for key in ("approvedCards", "succeededCards", "approvedChunks", "succeededChunks"))):
        raise ValueError("只接受未获准出站和装入向量的待审阅清单")
    return {"inventorySha256": sha256(raw).hexdigest(), "fullReleaseCards": len(valid),
            "pendingDocumentCards": len(states["pending"]), "approvedDocumentCards": 0, "installedVectorCards": 0,
            "notes": "排序回执只量测词法；语义、混合及外部精排无本批评分",
            "unmeasuredRoutes": {"vector": "PENDING_DOCUMENT_AND_QUERY_AUTHORIZATION",
                                 "hybridRrf": "PENDING_DOCUMENT_AND_QUERY_AUTHORIZATION",
                                 "externalRerank": "PENDING_RERANK_AUTHORIZATION"},
            "rows": [{"id": case["id"], "expectedEvidenceCount": len(case["evidence"]),
                      "expectedEvidencePending": [ref for ref in case["evidence"] if ref in states["pending"]],
                      "expectedEvidenceOutsideCandidates": [ref for ref in case["evidence"] if ref not in states["pending"]],
                      "queryApproval": "NOT_ASSESSED_IN_THIS_RECEIPT", "vectorRouteStatus": "NOT_MEASURED"}
                     for case in cases]}



def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--origin", required=True, help="隔离的回环 Elasticsearch")
    parser.add_argument("--snapshot-receipt", required=True, type=Path, help="全文安装回执")
    parser.add_argument("--corpus", required=True, choices=MODE_CORPUS)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--semantic-inventory", type=Path, help="同一快照的未获准语义清单，用于逐题登记覆盖与未测")
    args = parser.parse_args()
    origin = urlsplit(args.origin)
    if (origin.scheme != "http" or origin.hostname != "127.0.0.1" or not origin.port or origin.path not in ("", "/")
            or origin.username or origin.password or origin.query or origin.fragment):
        parser.error("只接受隔离 Elasticsearch 的回环 HTTP 地址")
    receipt = json.loads(args.snapshot_receipt.read_bytes())
    alias = receipt["alias"]
    api_key = os.environ.get("BIZATLAS_V2_SEARCH_PUBLICATION_READ_API_KEY", "")
    if (receipt["sequence"] != RELEASE or ranking.ALIAS.fullmatch(alias) is None
            or ranking.API_KEY.fullmatch(api_key) is None):
        parser.error("需要 R81 全文安装回执及隔离环境只读 API Key")
    origin = args.origin.rstrip("/")
    search = ranking.es_search(origin, alias, api_key)
    documents = ranking.snapshot(search, receipt)
    precise = {doc["knowledgeId"]: f'{doc["knowledgeId"]}@{doc["version"]}' for doc in documents}
    valid = set(precise.values())
    if args.corpus == "development":
        cases, corpus_sha = development.load_cases(development.DEFAULT_CORPUS)
    else:
        cases, corpus_sha = global_search.load_cases(global_search.CORPORA[args.corpus])
    if args.corpus == "applicationR81":
        # 原 80 题部分只登记稳定标识。已核 R81 快照每个标识仅有一个精确版本。
        cases = [{**case, "evidence": [precise.get(ref, ref) for ref in case["evidence"]]} for case in cases]
    variants = evaluate(cases, valid, search, ranking.es_request(origin, alias, api_key))
    report = {"sequence": RELEASE, "policyEpoch": receipt["policyEpoch"], "documents": len(documents),
              "contentSha256": receipt["contentSha256"], "corpus": args.corpus, "corpusSha256": corpus_sha,
              "scope": "ISOLATED_ELASTICSEARCH_ONLY", "diagnosticDepth": DEPTH, "variants": variants}
    if args.semantic_inventory:
        report["vectorEligibility"] = vector_eligibility(args.semantic_inventory.read_bytes(), receipt, valid, cases)
    development.save(args.output, report)


if __name__ == "__main__":
    main()
