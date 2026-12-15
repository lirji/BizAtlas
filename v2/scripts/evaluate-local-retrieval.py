"""R83 隔离回放。输入仅使用同读者已核准的 Authority 摘录与同策略搜索回执。"""
import argparse
from hashlib import sha256
import json
from pathlib import Path
from time import monotonic
from urllib.request import Request, build_opener, HTTPRedirectHandler, ProxyHandler
from uuid import uuid4


class NoRedirect(HTTPRedirectHandler):
    """本地隔离样本只发往当前实验的回环端口。"""

    def redirect_request(self, *args):
        return None


def fuse(*lists):
    """按排名融合。精确版本去重，保留同分时的原始来源顺序。"""
    scores = {}
    for candidates in lists:
        for rank, ref in enumerate(dict.fromkeys(candidates), 1):
            scores[ref] = scores.get(ref, 0) + 1 / (60 + rank)
    return sorted(scores, key=scores.get, reverse=True)[:20]


def select(ranking, primary):
    """保留首卡和已披露的规则、流程与指标。只用融合前十补缺，保留初始卡的相对顺序。"""
    if not primary:
        return []
    retained = [ref for ref in primary if ref == primary[0] or ref.startswith(("rule.", "flow.", "metric."))]
    supplements = []
    for kind in ("rule.", "flow."):
        if len(retained) + len(supplements) >= 4:
            break
        if not any(ref.startswith(kind) for ref in retained):
            candidate = next((ref for ref in ranking[:10] if ref.startswith(kind)), None)
            if candidate:
                supplements.append(candidate)
    keep = set((retained + [ref for ref in primary if ref not in retained])[:4 - len(supplements)])
    return [ref for ref in primary if ref in keep] + supplements


def exact(item):
    ref = item["reference"]
    if ref["sequence"] != 83:
        raise ValueError("候选必须来自 R83 权威回执")
    return f'{ref["knowledgeId"]}@{ref["version"]}'


def evaluate(port, folder, dataset, model_path):
    import torch
    from transformers import AutoModel, AutoTokenizer

    torch.set_num_threads(3)
    model = AutoModel.from_pretrained(model_path, local_files_only=True, use_safetensors=True).eval()
    tokenizer = AutoTokenizer.from_pretrained(model_path, local_files_only=True)
    sources = json.loads((folder / "sources.json").read_bytes())
    if not sources or any(exact(item) != ref or not item["inputSha256"] for ref, item in sources.items()):
        raise ValueError("权威回执不完整")
    refs = list(sources)
    rows = json.loads((folder / f"{dataset}.json").read_bytes())
    collection = "p1_r83_" + uuid4().hex
    origin = f"http://127.0.0.1:{port}/collections/{collection}"
    client = build_opener(ProxyHandler({}), NoRedirect())

    def request(method, path="", data=None):
        body = json.dumps(data).encode() if data is not None else None
        req = Request(origin + path, data=body, method=method, headers={"Content-Type": "application/json"})
        with client.open(req, timeout=30) as response:
            return json.load(response)["result"]

    @torch.inference_mode()
    def encode(texts):
        inputs = tokenizer(texts, padding=True, return_tensors="pt")
        if inputs.input_ids.shape[1] > 512:
            raise ValueError("输入超过模型上限")
        vectors = model(**inputs).last_hidden_state[:, 0]
        normalized = torch.nn.functional.normalize(vectors, dim=1)
        if not torch.isfinite(normalized).all() or not (normalized.norm(dim=1) > .999).all():
            raise ValueError("无效向量")
        return normalized.tolist(), inputs.attention_mask.sum().item()

    start = monotonic()
    dim = model.config.hidden_size
    request("PUT", data={"vectors": {"size": dim, "distance": "Cosine"}})
    try:
        tokens = 0
        for offset in range(0, len(refs), 24):
            batch = refs[offset:offset + 24]
            texts = [sources[ref]["title"] + "\n" + sources[ref]["excerpt"] for ref in batch]
            vectors, count = encode(texts)
            tokens += count
            points = [{"id": offset + i, "vector": vectors[i],
                       "payload": {"ref": ref, "sequence": 83, "sha256": sources[ref]["inputSha256"]}}
                      for i, ref in enumerate(batch)]
            request("PUT", "/points?wait=true", {"points": points})
        info = request("GET")
        if info["points_count"] != len(refs):
            raise ValueError("写入数量不一致")
        result = {"collection": collection, "dimensions": dim, "points": len(refs),
                  "sourceDigest": sha256((folder / "sources.json").read_bytes()).hexdigest(),
                  "documentTokens": tokens, "buildSeconds": monotonic() - start, "queries": []}
        for row in rows:
            start = monotonic()
            vectors, count = encode(["为这个句子生成表示以用于检索相关文章：" + row["question"]])
            encoded = monotonic()
            hits = request("POST", "/points/query", {"query": vectors[0], "limit": 20, "with_payload": True,
                                                      "params": {"exact": True}})["points"]
            semantic = []
            for hit in hits:
                payload = hit["payload"]
                ref = payload["ref"]
                if payload["sequence"] != 83 or sources[ref]["inputSha256"] != payload["sha256"]:
                    raise ValueError("向量与权威引用不一致")
                semantic.append(ref)
            es = row["es"]
            if not set(es) <= sources.keys():
                raise ValueError("词法候选超出读取范围")
            mixed = fuse(es, semantic)
            original = []
            for item in row["answer"].get("evidence", []):
                ref = exact(item)
                if ref not in sources or item["excerpt"] != sources[ref]["excerpt"]:
                    raise ValueError("回答引用与权威摘录不一致")
                original.append(ref)
            chosen = select(mixed, original) if original else []
            result["queries"].append({"id": row["id"], "A": original, "B": es, "C": semantic,
                                      "D": mixed, "G": chosen, "queryTokens": count,
                                      "embedMs": (encoded - start) * 1000, "queryMs": (monotonic() - encoded) * 1000})
        with (folder / f"{dataset}-retrieval.json").open("x") as output:
            json.dump(result, output, ensure_ascii=False)
    finally:
        request("DELETE")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("port", type=int)
    parser.add_argument("folder", type=Path)
    parser.add_argument("dataset", choices=["dev", "blind"])
    parser.add_argument("model_path", type=Path)
    args = parser.parse_args()
    evaluate(args.port, args.folder, args.dataset, args.model_path)
