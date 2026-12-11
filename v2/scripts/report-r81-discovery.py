"""Replay frozen R81 search routes and produce a private source review queue without network calls."""

import argparse
from collections import Counter
import gzip
from hashlib import sha256
from enum import StrEnum
from importlib import import_module
import json
from pathlib import Path
import re
import unicodedata

from semantic_sections import exact_cards


vector = import_module("evaluate-r81-vector-recall")
semantic = vector.semantic
development = vector.development
RELEASE = vector.RELEASE
MODES = ("bm25", "normalizedCoverage", "vector", "bm25HybridRrf", "hybridRrf")
ROUTED = "exactAwareLexicalOrRrf"
EXPLICIT_ID = re.compile(r"(?<![a-z0-9.-])[a-z][a-z0-9-]*(?:\.[a-z][a-z0-9-]*)+(?:@[1-9][0-9]*)?(?![a-z0-9@.-])")
QUOTED = re.compile(r'「([^」]+)」|“([^”]+)”|《([^》]+)》|"([^"]+)"')


class ReviewState(StrEnum):
    THIRD_PARTY_LOCAL_ONLY = "THIRD_PARTY_LOCAL_ONLY"
    INSTALLED_PREVIOUS_GRANT = "INSTALLED_PREVIOUS_GRANT"
    PENDING_SOURCE_AND_USE_REVIEW = "PENDING_SOURCE_AND_USE_REVIEW"


def normalize(text):
    return " ".join(unicodedata.normalize("NFKC", text).casefold().split())


def exact_query(question, ids, titles):
    """只在题面明确给出 ID、完整标题或引号中的完整标题时保护词法入口。"""
    text = normalize(question)
    return (text in titles
            or any(match[0] in ids for match in EXPLICIT_ID.finditer(text))
            or any(any(value and normalize(value) in titles for value in match.groups())
                   for match in QUOTED.finditer(text)))


def choose_route(question, ready, ids, titles):
    if exact_query(question, ids, titles):
        return "EXACT_QUERY_LEXICAL", "normalizedCoverage"
    if not ready:
        return "NO_VECTOR_LEXICAL", "normalizedCoverage"
    return "AUTHORIZED_VECTOR_RRF", "hybridRrf"


def replay(corpus, cases, digest, documents, members):
    ids = {value for doc in documents.values()
           for value in (doc["knowledgeId"], f'{doc["knowledgeId"]}@{doc["version"]}')}
    titles = {normalize(doc["title"]) for doc in documents.values()}
    expected_ids = [case["id"] for case in cases]
    coverage = corpus["coverageByCase"]
    if corpus["corpusSha256"] != digest or [row["id"] for row in coverage] != expected_ids:
        raise ValueError("候选回执的题集摘要或题目顺序不符")
    by_mode = {mode: corpus["variants"][mode]["rows"] for mode in MODES}
    if any([row["id"] for row in rows] != expected_ids for rows in by_mode.values()):
        raise ValueError("某候选路径缺少同题回执")
    replayed = []
    routes = Counter()
    uncovered = {mode: [] for mode in (*MODES, ROUTED)}
    for position, (case, grant) in enumerate(zip(cases, coverage)):
        refs = set(case["evidence"])
        absent = refs - members
        ready = grant["queryVectorReceived"]
        if (case["release"] != RELEASE or type(ready) is not bool
                or grant["expectedEvidence"] != len(refs)
                or set(grant["expectedWithVectors"]) != refs & members
                or set(grant["expectedWithoutVectors"]) != absent):
            raise ValueError("题目获准向量覆盖或冻结发行与候选快照不符")
        ranks = {mode: rows[position]["ranks"] for mode, rows in by_mode.items()}
        if any(values.keys() != refs or any(rank is not None and (type(rank) is not int or rank < 1)
                                          for rank in values.values()) for values in ranks.values()):
            raise ValueError("逐题排名未覆盖精确证据")
        if ready != (by_mode["vector"][position]["status"] == "MEASURED"):
            raise ValueError("向量回执的实际测量状态不符")
        if not ready and ranks["hybridRrf"] != ranks["normalizedCoverage"]:
            raise ValueError("混合检索在无查询向量时未退回原词法路径")
        reason, selected = choose_route(case["question"], ready, ids, titles)
        routes[reason] += 1
        ranks[ROUTED] = ranks[selected]
        replayed.append({"id": case["id"], "route": reason, "ranks": ranks[ROUTED]})
        if absent:
            for mode, values in ranks.items():
                uncovered[mode].append({"id": case["id"], "ranks": {ref: values[ref] for ref in sorted(absent)}})
    return {"corpusSha256": digest, "caseCount": len(cases), "routes": dict(sorted(routes.items())),
            "variants": {mode: development.ranking_metrics(rows)
                         for mode, rows in {**by_mode, ROUTED: replayed}.items()},
            "unvectorizedEvidence": {
                "cases": len(uncovered[ROUTED]),
                "references": sum(len(row["ranks"]) for row in uncovered[ROUTED]),
                "variants": {mode: development.ranking_metrics(rows) if rows else None
                             for mode, rows in uncovered.items()}, "rows": uncovered},
            "routingRows": replayed}


def vector_members(snapshot, preservation, report, documents):
    """只认已备份候选物理记录和完全对账的 Authority 输入，留存回执本身不能扩大授权。"""
    with gzip.open(snapshot, "rb") as stream:
        raw = stream.read(50_000_001)
    proof = json.loads(preservation.read_bytes())
    if (len(raw) > 50_000_000 or sha256(raw).hexdigest() != proof["snapshotSha256"]
            or proof["activated"] is not False):
        raise ValueError("候选向量备份与未启用的保存回执不符")
    saved = json.loads(raw)
    receipt, records = saved["receipt"], saved["records"]
    baseline = {"sequence": report["context"]["sequence"], "policyEpoch": report["context"]["policyEpoch"]}
    context = vector.vector_context(baseline, receipt)
    if (context != report["context"] or receipt["activated"] is not False
            or len(records) != receipt["chunks"] or len(records) != proof["documents"]
            or len(records) != report["installedChunks"]):
        raise ValueError("候选向量配置、发行或分片条数不符")
    seen, members = set(), set()
    for record in records:
        doc = record["_source"]
        key = f'{RELEASE}~{doc["knowledgeId"]}~{doc["version"]}'
        locator = f'{doc["knowledgeId"]}@{doc["version"]}#{doc["ordinal"]}'
        if (key not in documents or doc["inputSha256"] != documents[key]["inputSha256"]
                or locator in seen or any(doc[field] != item for field, item in context.items())):
            raise ValueError("候选向量分片未绑定精确发行、权威字段或分片位置")
        semantic.check_vector(doc["vector"], receipt["dimensions"])
        seen.add(locator)
        members.add(f'{doc["knowledgeId"]}@{doc["version"]}')
    if len(members) != report["installedVectorCards"]:
        raise ValueError("实际向量卡覆盖数与冻结检索回执不一致")
    return members


def review_queue(cards, documents, installed, content_digest):
    rows = []
    counts = Counter()
    by_domain = {}
    for (identifier, version), (card, path, sources) in sorted(cards.items()):
        ref = f"{identifier}@{version}"
        # 有引用的第三方资料留本地，缺少登记也不能推定拥有外发许可。
        if sources:
            state = ReviewState.THIRD_PARTY_LOCAL_ONLY
            risk = "LICENSE_LIMITED" if all(s["reuse"] != "UNKNOWN" for s in sources) else "SOURCE_LICENSE_UNKNOWN"
            if ref in installed:
                raise ValueError("既有候选含第三方来源，需要人工核对审批冲突")
        elif ref in installed:
            state, risk = ReviewState.INSTALLED_PREVIOUS_GRANT, "NEW_USE_REQUIRES_REVIEW"
        else:
            state, risk = ReviewState.PENDING_SOURCE_AND_USE_REVIEW, "ORIGIN_OR_PERMISSION_UNVERIFIED"
        domain = card["classification"]["domain"]
        topic = card["classification"]["topic"]
        counts[state] += 1
        if state is ReviewState.PENDING_SOURCE_AND_USE_REVIEW:
            # 按领域和专题先各取一个可追溯成员，不使用评测标签挑选。
            by_domain.setdefault(domain, {}).setdefault(topic, ref)
        rows.append({"reference": ref, "cardFile": path, "domain": domain, "topic": topic, "type": card["type"],
                     "inputSha256": documents[f"{RELEASE}~{identifier}~{version}"]["inputSha256"], "sources": sources,
                     "state": state, "risk": risk, "currentUse": "LOCAL_LEXICAL", "requestedUse": "DOCUMENT_EMBEDDING",
                     "automaticApproval": False})
    return {"release": RELEASE, "contentSha256": content_digest, "counts": dict(sorted(counts.items())),
            "firstReviewByDomainAndTopic": by_domain, "cards": rows}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for param in ("vector-comparison", "authority-snapshot", "vector-snapshot", "preservation-receipt",
                  "search-output", "review-output"):
        parser.add_argument("--" + param, required=True, type=Path)
    args = parser.parse_args()
    try:
        vector_receipt = args.vector_comparison.read_bytes()
        prior = json.loads(vector_receipt)
        if (prior["scope"] != "ISOLATED_ELASTICSEARCH_ONLY"
                or prior["context"]["workspace"] != vector.lexical.WORKSPACE):
            raise ValueError("只接受已冻结的隔离 Elasticsearch 对照回执")
        epoch, documents = semantic.verified_snapshot(args.authority_snapshot, prior["releaseCards"],
                                                       RELEASE, prior["contentSha256"])
        if epoch != prior["context"]["policyEpoch"]:
            raise ValueError("全文和向量候选的授权修订不符")
        members = vector_members(args.vector_snapshot, args.preservation_receipt, prior, documents)
        cases = {"development": development.load_cases(development.DEFAULT_CORPUS),
                 "historicalFrozen": vector.lexical.global_search.load_cases(
                     vector.lexical.global_search.CORPORA["independentR81"])}
        ranking = {name: replay(prior["corpora"][name], *source, documents, members)
                   for name, source in cases.items()}
        review = review_queue(exact_cards(development.ROOT / "knowledge-data", RELEASE, documents),
                              documents, members, prior["contentSha256"])
        development.save(args.search_output, {"scope": "OFFLINE_FROZEN_RANK_REPLAY", "release": RELEASE,
                                              "policyEpoch": epoch, "contentSha256": prior["contentSha256"],
                                              "vectorReceiptSha256": sha256(vector_receipt).hexdigest(),
                                              "releaseCards": len(documents), "installedVectorCards": len(members),
                                              "newIndependentCases": 0, "newProviderCalls": 0, "corpora": ranking})
        development.save(args.review_output, review)
    except (ValueError, KeyError, TypeError, OSError) as invalid:
        parser.error(str(invalid))


if __name__ == "__main__":
    main()
