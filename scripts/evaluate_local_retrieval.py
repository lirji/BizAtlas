"""Compare local vector and rank fusion with a frozen Java retrieval receipt."""
import argparse
import csv
import hashlib
import json
import math
import time
import urllib.request
from pathlib import Path

from verify_knowledge import DATA, load_seed, read, release_plans, validators

EMBED = "http://127.0.0.1:11434/api/embed"
BATCH_SIZE = 32
RETURN_LIMIT = 6
FUSION_WINDOW = 20
FUSION_RANK_OFFSET = 60


def embed(model, texts):
    data = json.dumps({"model": model, "input": texts, "truncate": True}).encode()
    with urllib.request.urlopen(urllib.request.Request(EMBED, data=data,
                                 headers={"Content-Type": "application/json"}), timeout=120) as body:
        result = json.load(body)["embeddings"]
    if len(result) != len(texts):
        raise ValueError("模型向量数量与输入不一致")
    return [unit(vector) for vector in result]


def unit(vector):
    norm = math.sqrt(sum(x * x for x in vector))
    if not norm:
        raise ValueError("收到零向量")
    return [x / norm for x in vector]


def fuse(lexical, vector):
    # 固定权重。两个候选结果只按名次融合，避免把不同尺度的分值直接相加。
    scores = {}
    for ranking in (lexical, vector):
        for rank, ref in enumerate(ranking, 1):
            scores[ref] = scores.get(ref, 0) + 1 / (FUSION_RANK_OFFSET + rank)
    return sorted(scores, key=lambda ref: (-scores[ref], ref))[:RETURN_LIMIT]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--corpus", type=Path, required=True)
    parser.add_argument("--lexical", type=Path, required=True)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--model", default="nomic-embed-text")
    args = parser.parse_args()
    lexical = read(args.lexical)
    if hashlib.sha256(args.corpus.read_bytes()).hexdigest() != lexical["corpusSHA256"]:
        raise ValueError("题集与 Java 检索回执不一致")
    plan = next(plan for plan in release_plans() if plan["sequence"] == lexical["release"])
    _, cards, _ = load_seed(validators(), plan)
    ordered_refs = sorted(cards)
    started = time.monotonic()
    vectors = []
    for begin in range(0, len(ordered_refs), BATCH_SIZE):
        batch = [cards[ref] for ref in ordered_refs[begin:begin + BATCH_SIZE]]
        texts = [f"search_document: {card['title']} {card['summary']} "
                 + " ".join(value for key, value in card["body"].items() if key != "level")[:600]
                 for card in batch]
        vectors.extend(embed(args.model, texts))
    build_millis = round((time.monotonic() - started) * 1000)
    by_case = {row["id"]: row["refs"] for row in lexical["cases"]}
    with args.corpus.open(encoding="utf-8") as source:
        cases = list(csv.DictReader(source, delimiter="\t"))

    rows = []
    for case in cases:
        start = time.monotonic()
        query, = embed(args.model, ["search_query: " + case["question"]])
        vector_rank = [ref for score, ref in sorted(
            ((math.sumprod(query, vector), ref) for ref, vector in zip(ordered_refs, vectors, strict=True)),
            key=lambda hit: (-hit[0], hit[1]))[:FUSION_WINDOW]]
        lexical_rank = by_case[case["id"]]
        hybrid = fuse(lexical_rank, vector_rank)
        lists = {"lexical": lexical_rank, "vector": vector_rank[:RETURN_LIMIT], "hybrid": hybrid}
        expected = set(case["proof_ids"].split(","))
        hits = {kind: any(ref.split("@", 1)[0] in expected for ref in refs) for kind, refs in lists.items()}
        rows.append({"id": case["id"], "hits": hits, "refs": lists,
                     "vectorMillis": round((time.monotonic() - start) * 1000)})

    verdict = {"release": plan["sequence"], "corpusSHA256": lexical["corpusSHA256"], "model": args.model,
               "cards": len(ordered_refs), "buildMillis": build_millis,
               "javaP95Millis": lexical["p95Millis"],
               "vectorP95Millis": sorted(item["vectorMillis"] for item in rows)[(len(rows)*95+99)//100-1],
               "hits": {kind: sum(row["hits"][kind] for row in rows) for kind in rows[0]["hits"]},
               "cases": rows}
    args.out.write_text(json.dumps(verdict, ensure_ascii=False, indent=2) + "\n")
    print(verdict["hits"], f"本机向量构建 {build_millis}ms")


if __name__ == "__main__":
    main()
