"""R83 隔离对照。仅使用同轮权威回执，模型输入与评分材料严格分开。"""
from hashlib import sha256
import json
from pathlib import Path
import subprocess
import tempfile


def read(path):
    return json.loads(path.read_bytes())


def write(path, data):
    with path.open("x", encoding="utf-8") as output:
        json.dump(data, output, ensure_ascii=False, separators=(",", ":"))


def keyed(rows):
    index = {row["id"]: row for row in rows}
    if len(index) != len(rows) or not all(isinstance(k, str) and k for k in index):
        raise ValueError("问题标识异常")
    return index


def reference(card):
    ref = card["reference"]
    if ref["sequence"] != 83 or type(ref["version"]) is not int or ref["version"] < 1:
        raise ValueError("来源发行或版本异常")
    return f'{ref["knowledgeId"]}@{ref["version"]}'


def inputs(rows, sources, candidate, oracle):
    """对缺证对照保留实际检索噪声，不能因人工标注清空上下文而虚增拒答率。"""
    if rows.keys() != candidate.keys() or (oracle is not None and rows.keys() != oracle.keys()):
        raise ValueError("对照题目集合不一致")
    plan = []
    for key, row in rows.items():
        answer = candidate[key]["answer"]
        if row["answer"]["sequence"] != 83 or answer["sequence"] != 83:
            raise ValueError("回执发行不一致")
        refs = [reference(c) for c in answer["evidence"]]
        if oracle is not None:
            manual = oracle[key]["refs"]
            if not isinstance(manual, list):
                raise ValueError("人工选卡格式异常")
            refs = manual or refs
        if len(refs) > 4 or len(set(refs)) != len(refs):
            raise ValueError("证据重复或超限")
        for ref in refs:
            if ref != reference(sources[ref]) or not sources[ref]["excerpt"]:
                raise ValueError("缺少可读的精确来源")
        tools = row["answer"].get("businessTools", {})
        if tools != answer.get("businessTools", {}):
            raise ValueError("试算回执发生变化")
        for tool in tools.values():
            if reference(tool.get("receipt", tool)) not in refs:
                raise ValueError("试算引用不在本题已核证据中")
        plan.append({"id": key, **{route: refs for route in "ABCDG"}})
    return plan


def supplement(selected, ranking):
    """只在两路已查得的版本中补一次同主题规则或流程，保留首卡、指标及原决策依据。"""
    def topic(ref):
        return ref.partition(".")[2].partition("@")[0]

    pool = list(dict.fromkeys(ranking["D"] + ranking["B"] + ranking["C"]))
    for anchor in selected:
        for kind in ("rule.", "flow."):
            def matches(ref):
                return ref.startswith(kind) and topic(ref) == topic(anchor)

            if any(map(matches, selected)):
                continue
            addition = next(filter(matches, pool), None)
            if not addition:
                continue
            for victim in selected[:0:-1]:
                if victim != anchor and not victim.startswith(("rule.", "flow.", "metric.")):
                    return [r for r in selected if r != victim] + [addition]
    return selected


def prepare(folder, dataset, jar, dest, oracle_file=None, expand=False):
    rows = keyed(read(folder / f"{dataset}.json"))
    raw = (folder / "sources.json").read_bytes()
    retrieval = read(folder / f"{dataset}-retrieval.json")
    if sha256(raw).hexdigest() != retrieval["sourceDigest"] or keyed(retrieval["queries"]).keys() != rows.keys():
        raise ValueError("权威回执或题集与冻结召回不一致")
    sources = json.loads(raw)
    candidate = keyed(read(folder / f"{dataset}-K.json"))
    oracle = keyed(read(oracle_file)) if oracle_file else None
    plan = inputs(rows, sources, candidate, oracle)
    if expand:
        if oracle is not None:
            raise ValueError("人工选卡不得参与召回实验")
        rankings = keyed(retrieval["queries"])
        for item in plan:
            if not rows[item["id"]]["answer"].get("businessTools"):
                refs = supplement(item["A"], rankings[item["id"]])
                for route in "ABCDG":
                    item[route] = refs
    dest.mkdir(mode=0o700, exist_ok=False)
    with tempfile.TemporaryDirectory(dir=dest) as tmp:
        work = Path(tmp)
        write(work / "sources.json", sources)
        write(work / f"{dataset}.json", [{"id": k, "question": r["question"]} for k, r in rows.items()])
        write(work / f"{dataset}-retrieval.json", {"queries": plan})
        subprocess.run(["bash", Path(__file__).with_name("replay-passages.sh"), work, dataset, jar], check=True)
        replay = keyed(read(work / f"{dataset}-passages.json"))
    packets, records = [], []
    for i, item in enumerate(plan, 1):
        key = item["id"]
        question = rows[key]["question"]
        tools = rows[key]["answer"].get("businessTools")
        passages = replay[key]["passages"]
        refs, evidence = [], []
        for ref in item["A"]:
            for quote in passages[ref]:
                refs.append(ref)
                evidence.append(quote)
        if tools:
            refs.append("trial")
            evidence.append(tools)
        packets.append({"n": i, "question": question, "evidence": dict(enumerate(evidence, 1))})
        records.append({"id": key, "refs": refs, "points": [] if tools else replay[key]["points"]["A"],
                        "trial": tools, "selected": item["A"]})
    write(dest / "inputs.json", packets)
    write(dest / "baseline.json", records)
    write(dest / "digest.json", {name: sha256((dest / name).read_bytes()).hexdigest()
                                 for name in ("inputs.json", "baseline.json")})


if __name__ == "__main__":
    import argparse
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("folder", type=Path)
    parser.add_argument("dataset", choices=("dev", "blind"))
    parser.add_argument("jar", type=Path)
    parser.add_argument("dest", type=Path)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--oracle", "--selection", type=Path, dest="oracle_file")
    mode.add_argument("--expand", action="store_true")
    prepare(**vars(parser.parse_args()))
