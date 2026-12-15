"""构造无标准答案的候选标题对照，仅可在同一批次同一读者授权范围内使用。"""
import argparse
from hashlib import sha256
import json

from pathlib import Path
from oracle_context import keyed, read, reference, write


def pool(folder, dataset):
    raw = (folder / "sources.json").read_bytes()
    search = read(folder / f"{dataset}-retrieval.json")
    if sha256(raw).hexdigest() != search["sourceDigest"]:
        raise ValueError("权威摘要不匹配")
    sources = json.loads(raw)
    ranks = keyed(search["queries"])
    rows = keyed(read(folder / f"{dataset}.json"))
    candidates = keyed(read(folder / f"{dataset}-K.json"))
    if not rows.keys() == ranks.keys() == candidates.keys():
        raise ValueError("对照题目不匹配")
    for n, (key, row) in enumerate(rows.items(), 1):
        answer = candidates[key]["answer"]
        chosen = [reference(c) for c in answer["evidence"]]
        # 沿用缺证守门和试算回执，避免借重排改变可答资格或覆盖专用工具。
        rank = ranks[key]
        refs = chosen if not chosen or answer.get("businessTools") else list(dict.fromkeys(
            chosen + rank["D"] + rank["B"] + rank["C"]))
        if any(reference(sources[r]) != r for r in refs):
            raise ValueError("候选引用不匹配")
        titles = {i: [r.split(".")[0], sources[r]["title"]] for i, r in enumerate(refs, 1)}
        yield key, refs, {"n": n, "question": row["question"], "titles": titles, "fixed": len(refs) <= 4}


def selection(items, answers):
    result = []
    for (key, refs, packet), response in zip(items, answers, strict=True):
        if not isinstance(response, list) or len(response) != 2:
            raise ValueError("需要题序与位置")
        n, positions = response
        if (type(n) is not int or n != packet["n"] or not isinstance(positions, list)
                or len(positions) != min(len(refs), 4)
                or any(type(i) is not int or not 1 <= i <= len(refs) for i in positions)
                or len(set(positions)) != len(positions)
                or packet["fixed"] and positions != list(range(1, len(refs) + 1))):
            raise ValueError("题序或标题位置无效")
        result.append({"id": key, "refs": [refs[i-1] for i in positions]})
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("folder", type=Path)
    parser.add_argument("dataset", choices=("dev", "blind"))
    parser.add_argument("dest", type=Path)
    parser.add_argument("--positions", type=Path)
    args = parser.parse_args()
    items = list(pool(args.folder, args.dataset))
    write(args.dest, selection(items, read(args.positions)) if args.positions else [x[2] for x in items])
