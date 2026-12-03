"""Read-only term, match and evidence diagnostics for a verified reference release."""

import math
from time import monotonic
from urllib.parse import quote


TEXT_FIELDS = ("title", "indexedText")
TOKEN_SAMPLE = 40
CUTOFFS = (4, 6, 25, 75)
RRF_RANK_CONSTANT = 60


def reciprocal_rank_fusion(lexical, passages, depth):
    """Fuse card and passage ranks without relying on either score scale or evaluation labels."""
    started = monotonic()
    scores = {}
    for engine in (lexical, passages):
        for rank, ref in enumerate(engine["references"], 1):
            scores[ref] = scores.get(ref, 0) + (1 / (RRF_RANK_CONSTANT + rank))
    refs = sorted(scores, key=lambda ref: (-scores[ref], ref))[:depth]
    # 顺序执行两路的检索时间加融合开销，不含索引、网关和权威复核时间。
    millis = lexical["millis"] + passages["millis"] + (monotonic() - started) * 1000
    return {"references": refs, "millis": round(millis, 3)}


def metrics(references, expected, depth):
    result = {}
    for cutoff in CUTOFFS:
        if cutoff > depth:
            break
        ranks = [rank for rank, ref in enumerate(references[:cutoff], 1) if ref in expected]
        ideal = sum(1 / math.log2(rank + 1) for rank in range(1, min(len(expected), cutoff) + 1))
        result[str(cutoff)] = {
            "recall": round(len(ranks) / len(expected), 6),
            "reciprocalRank": round(1 / ranks[0], 6) if ranks else 0.0,
            "ndcg": round(sum(1 / math.log2(rank + 1) for rank in ranks) / ideal, 6),
        }
    return result


def field_vectors(request, doc_id=None, question=None):
    options = {"fields": TEXT_FIELDS, "positions": True, "offsets": False, "payloads": False,
               "term_statistics": False, "field_statistics": False}
    if doc_id is None:
        options["doc"] = dict.fromkeys(TEXT_FIELDS, question)
        reply = request("/_termvectors", options)
    else:
        reply = request("/_termvectors/" + quote(doc_id, safe=""), options)
        if not reply.get("found"):
            raise ValueError("诊断时无法回读快照中已核对的精确文档")
    return {field: reply.get("term_vectors", {}).get(field, {}).get("terms", {}) for field in TEXT_FIELDS}


def token_sample(terms):
    positioned = ((entry["position"], term) for term, stats in terms.items() for entry in stats["tokens"])
    return [{"position": pos, "term": term} for pos, term in sorted(positioned)[:TOKEN_SAMPLE]]


def score_fields(terms, query_terms):
    overlap = sorted(set(terms) & set(query_terms))
    return {"distinctTerms": len(terms),
            "indexedTokenSample": token_sample(terms),
            "matchedQueryTerms": [{"term": term, "frequency": terms[term]["term_freq"]} for term in overlap]}


def match_reason(references, ref, matched, depth):
    if ref in references:
        rank = references.index(ref) + 1
        return {"position": rank, "status": "TOP_FOUR" if rank <= 4 else "BELOW_TOP_FOUR"}
    return {"position": None, "status": "BEYOND_WINDOW" if matched and len(references) == depth else "NO_MATCH"}


def diagnose(request, sequence, query, question, expected, present, rankings, depth):
    query_fields = field_vectors(request, question=question)
    evidence = []
    for ref in sorted(expected):
        if ref not in present:
            evidence.append({"reference": ref, "indexed": False})
            continue
        key, version = ref.rsplit("@", 1)
        doc_id = f"{sequence}~{key}~{version}"
        terms = field_vectors(request, doc_id=doc_id)
        explanation = request("/_explain/" + quote(doc_id, safe=""), {"query": query})
        matched = explanation["matched"]
        position = match_reason(rankings["elasticBm25"]["references"], ref, matched, depth)
        if (position["position"] is not None) != matched and position["status"] != "BEYOND_WINDOW":
            raise ValueError("Elasticsearch 排名与精确文档解释不一致")
        evidence.append({
            "reference": ref, "indexed": True,
            "elasticsearch": {**position, "matched": matched, "score": explanation["explanation"]["value"]},
            "lucenePositions": {name: score["references"].index(ref) + 1 if ref in score["references"] else None
                                for name, score in rankings.items() if name.startswith("lucene")},
            "fields": {field: score_fields(terms[field], query_fields[field]) for field in TEXT_FIELDS},
        })
    return {
        "elasticsearchFieldTokens": {field: token_sample(terms) for field, terms in query_fields.items()},
        "evidence": evidence,
    }
