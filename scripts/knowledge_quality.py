"""Recompute the editorial inventory with exact release and card references."""
import argparse
from collections import Counter, defaultdict

from verify_knowledge import DATA, ROOT, load_seed, package_content, read, ref, release_plans, validators

LEDGER = DATA / "quality-reading" / "存量质量台账.md"
EXECUTION = DATA / "quality-reading" / "remediation-evidence.json"
HISTORICAL_BASELINE = 9
FOCUS_TYPES = ("FLOW", "RULE", "UX_PATTERN", "FUNCTION", "DOMAIN_MODEL", "METRIC")
NEXT_READING = {
    "CAPABILITY": "交代业务价值、职责与边界",
    "SCENARIO": "补参与方、正常路径和失败示例",
    "FUNCTION": "补前置输入、操作反馈与权限",
    "RULE": "补条件、结果、正反例和边界",
    "FLOW": "补责任交接、异常、对账与步骤依据",
    "UX_PATTERN": "补字段、筛选、操作、页面状态和预览依据",
    "METRIC": "补分母、去重、时间窗及算例",
    "DOMAIN_MODEL": "补对象关系、标识与约束示例",
    "ACCESS_PATTERN": "补角色、数据范围、允许及拒绝示例",
    "TECHNIQUE": "补选择条件、代价和故障处理",
    "CHECK": "补可执行输入、动作与结果断言",
    "CASE": "补上下文、处理结果与外推边界",
}


def table_text(value):
    return str(value).replace("|", "\\|").replace("\n", " ")


def body_size(card):
    return sum(len(text.strip()) for key, text in card["body"].items() if key != "level")


def render():
    plans = release_plans()
    baseline = next(plan for plan in plans if plan["sequence"] == HISTORICAL_BASELINE)
    plan = plans[-1]
    checks = validators()
    _, previous, _ = load_seed(checks, baseline)
    sources, cards, edges = load_seed(checks, plan)
    _, archive, archived_edges = load_seed(checks, plan, archive=True)
    articles = read(DATA / plan["design"]["reading"])
    teaching = read(DATA / plan["design"]["teaching"]) if plan["design"].get("teaching") else {}
    retained = teaching.get("retained", {})
    structured = read(DATA / plan["design"]["structured"])
    flow_presentations = read(DATA / "product-design/map-presentations.json")["flows"]
    flow_presentations.update(teaching.get("presentations", {}))
    topics = read(DATA / plan["catalog"])["topics"]
    manifests = {ref(pack): pack for file in plan["packages"]
                 for pack in [read(DATA / "packages" / file)]}
    edge_scope = {read(DATA / historical["catalog"])["version"]: load_seed(checks, historical)[2]
                  for historical in plans}
    usage = Counter()
    neighbors = defaultdict(set)
    duplicate_summaries = Counter((c["type"], c["summary"]) for c in cards.values())
    for edge in edges.values():
        neighbors[edge["source"]].add(edge["target"])
        neighbors[edge["target"]].add(edge["source"])
    modules = [(topic["title"], module) for topic in topics.values()
               for group in topic["moduleGroups"] for module in group["modules"]]
    for _, module in modules:
        usage.update(module["refs"])
    by_topic = defaultdict(list)
    for exact, card in cards.items():
        by_topic[card["classification"]["topic"]].append(exact)
    cards_with_case = {exact for exact in cards if cards[exact]["type"] == "CASE"
                       or any(cards[neighbor]["type"] == "CASE" for neighbor in neighbors[exact])}
    short = {exact for exact, card in cards.items() if body_size(card) < 90}
    authored = set(articles)
    accepted = set(retained) - authored
    reviewed = authored | accepted
    versions = {c["id"]: exact for exact, c in previous.items()}
    legacy = {exact for exact, card in cards.items() if card["id"] in versions}
    pending = cards.keys() - reviewed
    execution = read(EXECUTION) if EXECUTION.exists() else {}
    current_evidence = execution.get("releases", {}).get(str(plan["sequence"]), {})
    browser_tasks = current_evidence.get("tasks", {})
    rows = [
        "# BizAtlas 存量知识质量台账",
        "",
        f"基线为探索发行 {baseline['sequence']}（{len(previous)} 项），当前为探索发行 {plan['sequence']}（{len(cards)} 项）。",
        f"已对 {len(cards)} 个精确卡片、{len(modules)} 个模块和 {len(manifests)} 个研究包版本逐项做结构与关联扫描。"
        f"其中 {len(authored)} 项已深化，{len(accepted)} 项复核后保留原稿，{len(cards) - len(reviewed)} 项待复核。"
        "十二种类型支持差异化正文。",
        f"基线存量中 {len(legacy & pending)} 项待编辑复核。基线后新增 {len(cards) - len(legacy)} 项，其中 "
        f"{len(pending - legacy)} 项仍待逐项编辑复核。",
        "",
        "扫描采用可复算信号。正文少于 90 字只用于发现薄弱候选。案例信号来自直接可读的案例关系或该卡自身，内文是否有例子由编辑确认。"
        "无 E1 表示当前未申报公开来源观察。语义正确性、深度、是否缺例和术语是否易懂逐项由人工走查。"
        "当前缺少可靠使用频率数据，优先级依据业务复用、关联范围和薄弱信号。",
        "",
        "| 专题 | 卡片 | 已深化 | 复核保留 | 短正文待核 | 无直接案例且待复核 |",
        "| --- | ---: | ---: | ---: | ---: | ---: |",
    ]
    for topic, entries in by_topic.items():
        keys = set(entries)
        rows.append(f"| {topics[topic]['title']} | {len(keys)} | {len(keys & authored)} | {len(keys & accepted)} | "
                    f"{len((keys & short) - reviewed)} | {len(keys - cards_with_case - reviewed)} |")
    if current_evidence:
        previews = {exact for exact, card in cards.items() if card["type"] == "UX_PATTERN"}
        prototypes = {exact for exact, sample in structured.items() if sample.get("prototype")}
        flow_notes = teaching.get("flows", {})
        if not set(browser_tasks) <= cards.keys():
            raise ValueError("浏览器任务记录包含当前发行不可用版本")
        for exact, task in browser_tasks.items():
            if task["kind"] == "prototype" and exact not in prototypes:
                raise ValueError(f"{exact}: 任务回执缺少对应原型")
            if task["kind"] == "flow" and exact not in flow_notes:
                raise ValueError(f"{exact}: 任务回执缺少对应流程讲解")
        reading_base = execution.get("baseline", {}).get("reading", 0)
        complete_tasks = sum(task["kind"] != "ordinary" for task in browser_tasks.values())
        rows.extend(["", "## 整改验收口径", "",
            "| 维度 | 当前结果 |",
            "| --- | --- |",
            f"| 最新可读卡片／正文与关联机器检查 | {len(cards)}／{current_evidence['apiMatches']} |",
            f"| 编辑逐项已处理／其中无需修改 | {len(reviewed)}／{len(accepted)} |",
            f"| 已有正文解读／较整改基线净增 | {len(authored)}／{len(authored) - reading_base} |",
            f"| 本轮原卡正文升版 | {current_evidence['bodyRevisions']} |",
            f"| UX 结构化预览／全部 UX／本轮步进原型 | {current_evidence['previews']}／{len(previews)}／{len(prototypes)} |",
            f"| 有逐步讲解的流程／本轮增加讲解 | {len(flow_notes)}／{len(flow_notes) - execution['baseline']['explainedFlows']} |",
            f"| 本批实际同步结构化原型／流程讲解 | {current_evidence['prototypesInRuntime']}／{current_evidence['explainedInRuntime']} |",
            f"| 浏览器逐项比对／卡片总数 | {current_evidence.get('browserMatches', '—')}／{len(cards)} |",
            f"| 浏览器任务抽查整改项／同期普通页抽检 | {complete_tasks}／{len(browser_tasks) - complete_tasks} |",
            f"| 尚待编辑复核 | {len(cards) - len(reviewed)} |",
            "",
            "浏览器投影比对覆盖标题、正文组件、结构化预览、阅读解读及来源区。业务任务依据实际页面核查关键内容与可操作步骤。逐项回执见 remediation-evidence.json。"
            "普通页抽检记录只代表页面可读和布局已查，正文质量仍沿用下方复核队列。"
        ])
    rows.extend(["", "## 卡片复核队列", "",
                 "| 专题 | 精确知识 | 类型 | 优先级 | 复核信号 | 当前状态与行动 |",
                 "| --- | --- | --- | --- | --- | --- |"])
    for topic, entries in by_topic.items():
        pending = []
        for exact in entries:
            card = cards[exact]
            kind = card["type"]
            flags = []
            if exact in short:
                flags.append("正文短")
            if exact not in cards_with_case:
                flags.append("无直接案例关系")
            if not any(claim["level"] == "E1" for claim in card["claims"]):
                flags.append("待领域核验")
            if duplicate_summaries[(kind, card["summary"])] > 1:
                flags.append("同类摘要重复，核对范围")
            if (kind == "FLOW" and exact not in flow_presentations) or (kind == "UX_PATTERN" and exact not in structured):
                flags.append("补结构化展示依据")
            if not neighbors[exact]:
                flags.append("无直接关系，检查组织入口")
            priority = "P1" if usage[exact] >= 2 or kind in FOCUS_TYPES and (exact in short or len(neighbors[exact]) >= 4) else "P2"
            status = NEXT_READING[kind]
            if exact in authored:
                priority, status = "已深化", "新增导读、角色任务、术语、模拟案例和缺口"
                if (prior := versions.get(card["id"])) and prior != exact:
                    status += f"，修正旧版范围（{prior}）"
            elif exact in accepted:
                priority, status = "复核保留", table_text(retained[exact])
            if exact in browser_tasks:
                task = browser_tasks[exact]
                status += "；" + ("已抽看页面" if task["kind"] == "ordinary" else "业务任务已在浏览器核对")
            pending.append((priority, exact, table_text(card["title"]), kind, "、".join(flags) or "抽查实际可用性", status))
        for priority, exact, title, kind, flags, status in sorted(pending):
            rows.append(f"| {topics[topic]['title']} | {title} · `{exact}` | {kind} | {priority} | {flags} | {status} |")
    rows.extend(["", "## 模块导读与产品设计缺口", "",
                 "| 专题 | 目录模块 | 引用／已深化 | 当前版本关联检查 |",
                 "| --- | --- | ---: | --- |"])
    for topic, module in modules:
        refs = set(module["refs"])
        kinds = {cards[key]["type"] for key in refs}
        missing = [label for kind, label in (("FUNCTION", "功能"), ("FLOW", "流程"), ("UX_PATTERN", "页面"),
                    ("RULE", "规则"), ("METRIC", "指标"), ("CHECK", "验收"))
                   if kind not in kinds]
        flags = ("按任务核对" + "、".join(missing) + "入口") if missing else "走查异常与运营任务"
        rows.append(f"| {topic} | {table_text(module['title'])} · `{module['key']}` | "
                    f"{len(refs)}／{len(refs & authored)} | {flags} |")
    rows.extend(["", "## 研究包复用与精确闭包", "",
                 "| 包版本 | 用途 | 直接与继承知识 | 与当前解读相同的精确引用 | 已登记缺口 |",
                 "| --- | --- | ---: | ---: | ---: |"])
    for exact, pack in sorted(manifests.items()):
        closure = package_content(exact, manifests, archive, archived_edges, sources, edge_scope=edge_scope)
        keys = set(closure["cards"])
        rows.append(f"| {table_text(pack['title'])} · `{exact}` | {pack['kind']} | "
                    f"{len(keys)} | {len(keys & authored)} | "
                    f"{len(pack['gaps'])} |")
    rows.extend(["", "## 编辑复核次序", "",
                 "先走查跨系统入口、共享页面及已具备产品设计资产的流程和规则。用后续批次覆盖每条 P1 队列，"
                 "优先复用既有场景、案例和图形数据。续查活动风控、增长触达、CPS 退佣及 B/C 端共享旅程。"
                 "同题 P2 在对应系统深化时处理。新证据经领域复核后按独立版本更新。", ""])
    return "\n".join(rows)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--write", action="store_true")
    args = parser.parse_args()
    content = render()
    if args.write:
        LEDGER.write_text(content, encoding="utf-8")
    elif not LEDGER.exists() or LEDGER.read_text(encoding="utf-8") != content:
        raise SystemExit("存量质量台账需要更新，请执行 scripts/knowledge_quality.py --write")
    print("PASS: editorial inventory")


if __name__ == "__main__":
    main()
