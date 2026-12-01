"""Convert a runtime module matrix into an actionable, release-pinned workbench backlog."""

import argparse
import csv
import json
from collections import Counter
from pathlib import Path
from urllib.request import Request
from uuid import NAMESPACE_URL, uuid5

from verify_business_tasks import ENVFILE, login
from verify_mvp import ORIGIN, SPEC

SECTIONS = dict(OVERVIEW="业务概览", CAPABILITY="业务能力", SCENARIO="业务场景", CASE="业务案例",
                FUNCTION="系统功能", MENU="运营菜单", UX_PATTERN="页面设计", FLOW="业务流程", RULE="业务规则",
                METRIC="数据指标", DOMAIN_MODEL="领域模型", ACCESS_PATTERN="权限模式", TECHNIQUE="技术参考",
                CHECK="验收场景", DEPENDENCIES="上下游依赖", VISUAL="视觉表达", SOURCE="来源")
CONSTRUCTION = dict(OVERVIEW="CAPABILITY", MENU="UX_PATTERN", DEPENDENCIES="FLOW", VISUAL="UX_PATTERN", SOURCE="CASE")
RELATED = {"RELATED_UNLINKED", "REUSABLE_OTHER_DOMAIN", "PACK_ONLY"}
EMPTY = RELATED | {"MISSING"}
REASONS = dict(MISSING="无适用的已编排知识，先查同一业务和上下游，再按真实缺失研究",
               RELATED_UNLINKED="存在本模块关系候选，校验主责和具体适用环节后编排",
               REUSABLE_OTHER_DOMAIN="存在跨领域候选，核对原业务对象、终端和变体条件",
               PACK_ONLY="知识仅在研究包含有，回查授权及发行中的模块引用",
               UNREADABLE="当前授权无法回读发行成员，待核对访问和精确版本",
               UNASSESSED="栏目适用性待业务判断，保留待评估状态")


def plan(report):
    matrix = report["matrix"]
    rows = []
    for row in matrix["modules"]:
        empty = [section for section in row["sections"] if section["expected"] and section["state"] in EMPTY]
        signals = [finding["note"] for finding in row["findings"]]
        if not empty and row["knowledge"] > 2 and not signals and not row["plannedRelated"] and not row["unreadableRefs"]:
            continue
        ranked = sorted(empty, key=lambda item: (item["key"] not in ("SCENARIO", "FUNCTION", "MENU", "UX_PATTERN"),
                                                  item["state"] not in RELATED))
        details = []
        for section in ranked:
            refs = [candidate["ref"] for candidate in section["candidates"]]
            details.append(dict(section=section["key"], label=SECTIONS[section["key"]], state=section["state"],
                                candidates=refs, note=section.get("note") or REASONS.get(section["state"], section["state"])))
        rows.append(dict(module=row["key"], title=row["title"], topic=row["topic"], domain=row["domain"],
                         priority="P0" if len(empty) >= 2 or row["knowledge"] <= 1 else "P1",
                         cards=row["knowledge"], empty=details, gaps=row["gaps"], signals=signals,
                         plannedRelated=row["plannedRelated"], unreadableRefs=row["unreadableRefs"],
                         unassessed=[s["key"] for s in row["sections"] if s["state"] == "UNASSESSED"],
                         acceptance="同一发行从本模块打开，按岗位的独立操作查正例、失败及原凭证，并验证真实来源与精确复用。"))
    rows.sort(key=lambda row: (row["priority"], -len(row["empty"]), row["module"]))
    return rows


def register(rows, release):
    config = dict(line.split("=", 1) for line in ENVFILE.read_text().splitlines() if "=" in line)
    client = login(config)
    path = "/manage/content-tasks/batches"
    previous = {}
    with client.client.open(Request(ORIGIN + SPEC + "/manage/content-tasks"), timeout=12) as response:
        known = json.load(response)
    for task in known:
        if task["batch"]:
            previous.setdefault(task["batch"], []).append(task)
    for row in rows:
        key = row["module"]
        # 先读数据库回执。命令即使在写本地回执前退出，再运行也不会重复登记。
        batch = str(uuid5(NAMESPACE_URL, "bizatlas-module-closure-v1/" + key))
        if batch in previous:
            yield key, {"batch": batch, "tasks": [task["id"] for task in previous[batch]]}
            continue
        sections = row["empty"]
        prioritized = list(dict.fromkeys(CONSTRUCTION.get(item["section"], item["section"]) for item in sections))
        title = row["title"]
        note = f"{release} / {key} / {row['priority']}。"
        note += "。".join(item["label"] + "，" + item["note"] for item in sections)[:850]
        if row["signals"]:
            note += "。复核线索包括" + "、".join(row["signals"])[:450]
        if row["plannedRelated"]:
            note += f"。按能力主树追查 {row['plannedRelated']} 个相关待建节点，验证主责、场景及回执。"
        candidates = list(dict.fromkeys(
            f"{ref['id']}@{ref['version']}" if isinstance(ref, dict) else ref
            for item in sections for ref in item["candidates"]))
        if candidates:
            note += "。先回查 " + "、".join(candidates[:5])
        note += "。核查该模块缺失的角色操作、可见范围及逆向回执；取同类国内外官方操作、规则和公开示例。"
        note += row["acceptance"]
        items = [{"type": kind, "title": f"{title} · {SECTIONS[kind]}缺口复核与建设"} for kind in prioritized[:5]]
        if "CHECK" not in prioritized[:5]:
            items.append({"type": "CHECK", "title": f"{title} · 岗位业务与发行回读验收"})
        if len(items) == 1:
            items.append({"type": "SCENARIO", "title": f"{title} · 首要岗位任务与异常范围复核"})
        token = client.get("/session/csrf")
        result = client.call("POST", path, data={"kind": "GAP", "note": note[:1900], "topic": row["topic"],
                             "domain": row["domain"], "items": items},
                             headers={token["headerName"]: token["token"], "Idempotency-Key": batch})
        yield key, {"batch": batch, "tasks": [task["id"] for task in result]}


def export_matrix(matrix, destination):
    """保存有数量、状态、依据和可复用引用的逐栏目表，可按真实工作台筛查。"""
    tabs = dict(OVERVIEW="业务概览", CAPABILITY="业务能力", SCENARIO="业务场景", CASE="业务场景",
                FUNCTION="功能与设计", MENU="功能与设计", UX_PATTERN="功能与设计", FLOW="流程与规则",
                RULE="流程与规则", METRIC="流程与规则", VISUAL="关联呈现", SOURCE="关联资料")
    with destination.open("w", encoding="utf-8", newline="") as stream:
        writer = csv.writer(stream, delimiter="\t", lineterminator="\n")
        writer.writerow(("发行", "模块键", "模块", "Tab", "栏目", "已评估适用", "可读条目", "状态", "依据或原因", "候选精确引用"))
        for module in matrix["modules"]:
            intro = (matrix["release"]["sequence"], module["key"], module["title"])
            for section in module["sections"]:
                key = section["key"]
                refs = "、".join(f"{item['ref']['id']}@{item['ref']['version']}" for item in section["candidates"])
                writer.writerow((*intro, tabs.get(key, "研发参考"), SECTIONS[key], int(section["expected"]), section["count"],
                                 section["state"], section["note"] or REASONS.get(section["state"], "—"), refs or "—"))
            writer.writerow((*intro, "知识缺口", "已知边界与待取证", 1, len(module["gaps"]), "RECORDED",
                             " / ".join(module["gaps"]) or "—", "—"))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("matrix", type=Path)
    parser.add_argument("--out", required=True, type=Path)
    parser.add_argument("--tsv", type=Path, help="逐栏目核对表")
    parser.add_argument("--register", type=Path, metavar="RECEIPTS")
    args = parser.parse_args()
    report = json.loads(args.matrix.read_text())
    matrix = report["matrix"]
    rows = plan(report)
    statistics = Counter(section["section"] for row in rows for section in row["empty"])
    payload = dict(release=matrix["release"]["sequence"], modules=len(matrix["modules"]),
                   atLeastOne=sum(bool(row["empty"]) for row in rows),
                   atLeastTwo=sum(len(row["empty"]) >= 2 for row in rows),
                   unassessed=sum(s["state"] == "UNASSESSED" for m in matrix["modules"] for s in m["sections"]),
                   sectionBlanks=dict(statistics), backlog=rows)
    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n")
    if args.tsv:
        export_matrix(matrix, args.tsv)
    print(payload["release"], payload["modules"], payload["atLeastOne"], payload["atLeastTwo"], dict(statistics), flush=True)
    if args.register:
        saved = json.loads(args.register.read_text()) if args.register.exists() else {}
        for key, receipt in register(rows, payload["release"]):
            saved[key] = receipt
            args.register.write_text(json.dumps(saved, ensure_ascii=False, indent=2) + "\n")
        print(f"工作台回执 {len(saved)} 个模块")


if __name__ == "__main__":
    main()
