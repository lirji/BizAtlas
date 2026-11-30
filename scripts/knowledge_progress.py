"""Recompute the knowledge ledger from the current exchange release."""
import argparse
from collections import Counter

from verify_knowledge import DATA, ROOT, load_seed, read, release_plans, validators

TARGETS = dict(ecommerce=300, marketing=150, discovery=150, **{"b-end": 100, "c-end": 100},
               membership=80, commercialization=100, **{"open-platform": 80})
START = "<!-- BEGIN GENERATED KNOWLEDGE -->"
END = "<!-- END GENERATED KNOWLEDGE -->"
LEDGER = ROOT / "KNOWLEDGE_PROGRESS.md"


def render():
    plans = release_plans()
    checks = validators()
    previous_plan = plans[-2] if len(plans) > 1 else None
    baseline = load_seed(checks, previous_plan)[1] if previous_plan else {}
    sources, cards, edges = load_seed(checks, plans[-1])
    design = plans[-1].get("design", {})
    menus = read(DATA / design["menus"]) if design.get("menus") else []
    structured = read(DATA / design["structured"]) if design.get("structured") else {}
    reading = read(DATA / design["reading"]) if design.get("reading") else {}
    teaching = read(DATA / design["teaching"]) if design.get("teaching") else {}
    retained = len(set(teaching.get("retained", {})) - reading.keys())
    examples = [item["example"] for item in reading.values()]
    illustrations = {example["illustration"]["assetId"] for example in examples if "illustration" in example}
    pack_versions = plans[-1]["packages"]
    pack_ids = {read(DATA / "packages" / name)["id"] for name in pack_versions}
    catalog = read(DATA / plans[-1]["catalog"])
    per_topic = Counter(c["classification"]["topic"] for c in cards.values())
    initial = Counter(c["classification"]["topic"] for c in baseline.values())
    per_kind = Counter(c["type"] for c in cards.values())
    prior_kind = Counter(c["type"] for c in baseline.values())
    claimed_e1 = sum(c["level"] == "E1" for item in cards.values() for c in item["claims"])
    claimed_e2 = sum(any(c["level"] == "E2" for c in item["claims"]) for item in cards.values())
    modules_by_topic = {
        key: [m for group in topic.get("moduleGroups", []) for m in group["modules"]]
        for key, topic in catalog["topics"].items()
    }
    module_count = sum(map(len, modules_by_topic.values()))
    known_count = sum(bool(m["refs"]) for modules in modules_by_topic.values() for m in modules)
    domain_count = len({code for topic in catalog["topics"].values() for code in topic["domains"]})
    reviewed_modules = read(DATA / "product-design/map-presentations.json")["modules"]
    depth = Counter(review["depth"] for review in reviewed_modules.values()
                    if review["since"] <= plans[-1]["sequence"] and set(review["anchors"]) <= cards.keys())
    result = [
        START,
        "",
        f"当前累计 **{len(cards)} 张候选卡片**，覆盖 {len(per_topic)} 个有内容的专题。共有 {len(edges)} 条关系、"
        f"{len(sources)} 项公开来源和 {len(pack_ids)} 个研究包（{len(pack_versions)} 个版本）。"
        f"八专题基础规模参考为 {sum(TARGETS.values()):,} 个独立知识单元。",
        f"申报 E1 的陈述 {claimed_e1} 条。含 E2 陈述的卡片 {claimed_e2} 张。菜单模板 {len(menus)} 份，"
        f"可登记的结构化样例 {len(structured)} 份。{module_count} 个模块中，"
        f"{known_count} 个有精确卡片引用，{module_count - known_count} 个待建设。当前发行收录 {len(reading)} 项阅读解读，"
        f"{retained} 项复核后保留原稿。"
        "业务覆盖率另用固定参考清单核算。",
        f"业务领域 {domain_count} 个，能力卡片 {per_kind['CAPABILITY']} 张，菜单项 {sum(len(m['entries']) for m in menus)} 项。"
        f"页面知识 {per_kind['UX_PATTERN']} 张，独立案例 {per_kind['CASE']} 张，"
        f"已登记原创图 {len(illustrations)} 张、机制演示 {sum('comparison' in example for example in examples)} 个、"
        f"带数据的漏斗 {sum('funnel' in example for example in examples)} 个。"
        f"有深度验收登记的模块为 D1 {depth['D1']}、D2 {depth['D2']}、D3 {depth['D3']}。",
        "",
        "| 专题 | 最新发行新增 | 累计候选 | 长期参考 | 有精确卡片引用的模块 | 待建设模块 |",
        "| --- | ---: | ---: | ---: | ---: | ---: |",
    ]
    for key, topic in catalog["topics"].items():
        target = TARGETS.get(key, "—")
        modules = modules_by_topic[key]
        known = sum(bool(m["refs"]) for m in modules)
        result.append(f"| {topic['title']} | {per_topic[key] - initial[key]} | {per_topic[key]} | {target} | {known} | {len(modules) - known} |")

    batches = {folder: read(DATA / folder / "batch.json") for folder in plans[-1]["batches"]}
    result.extend([
        "", "发行累计规模", "",
        "| 探索发行 | 卡片 | 关系 | 公开来源 | 研究包版本 | 有引用模块 / 目录模块 |",
        "| ---: | ---: | ---: | ---: | ---: | ---: |",
    ])
    for plan in plans:
        release_catalog = read(DATA / plan["catalog"])
        release_modules = [m for t in release_catalog["topics"].values()
                           for g in t.get("moduleGroups", []) for m in g["modules"]]
        refs = sum(bool(m["refs"]) for m in release_modules)
        _, release_cards, release_edges = load_seed(checks, plan)
        result.append(f"| {plan['sequence']} | {len(release_cards)} | "
                      f"{len(release_edges)} | {len(read(DATA / plan['sources']))} | "
                      f"{len(plan['packages'])} | {f'{refs} / {len(release_modules)}' if release_modules else '—'} |")

    def placeholders(nodes):
        return sum(int(n["status"] == "PLANNED") + placeholders(n["children"]) for n in nodes)

    result.extend([
        "",
        "知识类型累计数量",
        "",
        "| 类型 | 最新发行新增 | 累计 |",
        "| --- | ---: | ---: |",
    ])
    result.extend(f"| `{kind}` | {n - prior_kind[kind]} | {n} |" for kind, n in sorted(per_kind.items()))
    result.extend([
        "",
        "模块与能力节点状态",
        "",
        "| 专题 | 已有候选内容的模块（引用数） | 待建设的模块 | 待建设能力节点（上轮 → 当前） |",
        "| --- | --- | --- | ---: |",
    ])
    old_topics = read(DATA / previous_plan["catalog"])["topics"] if previous_plan else {}
    for key, topic in catalog["topics"].items():
        modules = modules_by_topic[key]
        known = "、".join(f"{m['title']}（{len(m['refs'])}）" for m in modules if m["refs"])
        missing = "、".join(m["title"] for m in modules if not m["refs"])
        pending = sum(placeholders(d["groups"]) for d in topic["domains"].values())
        prior = sum(placeholders(d["groups"]) for d in old_topics.get(key, {}).get("domains", {}).values())
        result.append(f"| {topic['title']} | {known or '—'} | {missing or '—'} | {prior} → {pending} |")
    result.extend(["", "### 待建设能力明细", "",
                   "候选引用模块可能仍有待建子节点。节点以当前发行和稳定键定位。", ""])

    def planned_paths(nodes, prefix):
        for node in nodes:
            path = (*prefix, node["title"])
            if node["status"] == "PLANNED":
                yield f"- {' / '.join(path)} · `{node['key']}`"
            yield from planned_paths(node["children"], path)

    for topic in catalog["topics"].values():
        paths = [line for domain in topic["domains"].values()
                 for line in planned_paths(domain["groups"], (domain["title"],))]
        if paths:
            result.extend(["<details>", f"<summary>{topic['title']} · {len(paths)} 个待建设节点</summary>", "",
                           *paths, "", "</details>", ""])
    first_release = {}
    for plan in plans:
        for folder in plan["batches"]:
            first_release.setdefault(folder, plan["sequence"])
    result.extend(["", "发行清单中的交换批次", "", "| 批次 | 首次列入的发行 | 录入卡片 | 关系 |", "| --- | ---: | ---: | ---: |"])
    for folder, sequence in first_release.items():
        batch = batches[folder]
        result.append(f"| [{batch['batchId']}](knowledge-data/{folder}/batch.json) | {sequence} | {len(batch['cards'])} | {len(batch['relations'])} |")
    result.extend(["", END])
    return "\n".join(result)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--write", action="store_true", help="Replace the generated section in KNOWLEDGE_PROGRESS.md")
    args = parser.parse_args()
    current = LEDGER.read_text(encoding="utf-8")
    left, sep, remainder = current.partition(START)
    _, closed, right = remainder.partition(END)
    if not sep or not closed:
        raise ValueError("Missing generated section in " + str(LEDGER))
    updated = left + render() + right
    if args.write:
        LEDGER.write_text(updated, encoding="utf-8")
    elif updated != current:
        raise SystemExit("Knowledge ledger differs. Run scripts/knowledge_progress.py --write.")
    else:
        print("PASS: knowledge ledger matches the candidate release")


if __name__ == "__main__":
    main()
