"""Inventory the current readable release against its real MySQL manifest."""

import argparse
import json
from collections import Counter
from pathlib import Path
from urllib.parse import urlencode

from verify_mvp import ENVFILE, Http, LocalMysql

TYPES_TO_REVIEW = ("SCENARIO", "FUNCTION", "UX_PATTERN", "RULE", "FLOW", "METRIC", "CASE", "CHECK")


def inventory(pinned=None, compose_project=None, check_matrix=False):
    client = Http()
    password = next(line.split("=", 1)[1] for line in ENVFILE.read_text().splitlines()
                    if line.startswith("BIZATLAS_LOCAL_PASSWORD="))
    token = client.get("/session/csrf")
    client.call("POST", "/session", data={"username": "owner", "password": password},
                headers={token["headerName"]: token["token"]})
    current = client.get("/home")
    head = current["release"]
    # 专题可在后续发行新增。历史盘点须使用该发行自己的专题目录。
    home = current if pinned is None else client.get("/home", f"/home?release={pinned}")
    release = home["release"]
    sequence = release["sequence"]
    manifest, cards = LocalMysql(compose_project).rows(
        "SELECT JSON_ARRAY(m.sequence_no,COUNT(c.version_id)) "
        "FROM release_manifest m "
        "LEFT JOIN release_card c ON c.manifest_id=m.id "
        f"WHERE m.channel='EXPLORE' AND m.sequence_no={int(sequence)} GROUP BY m.id, m.sequence_no"
    )[0]
    if manifest != sequence:
        raise ValueError("Java 发行与 MySQL 探索发行头不一致")

    topics = []
    for topic in home["topics"]:
        path = f"/maps/{topic['key']}"
        query = {"release": sequence, "limit": 50}
        first = client.get("/maps/{view}", f"{path}?{urlencode(query)}")
        nodes = first["nodes"][:]
        cursor = first.get("nextCursor")
        while cursor:
            page = client.get("/maps/{view}", f"{path}?{urlencode(dict(query, cursor=cursor))}")
            nodes.extend(page["nodes"])
            cursor = page.get("nextCursor")
        if len({node["key"] for node in nodes}) != len(nodes):
            raise ValueError(f"{topic['key']} 的能力节点标识重复")
        modules = []
        for group in first["moduleGroups"]:
            for module in group["modules"]:
                detail = client.get("/maps/{view}", f"{path}?{urlencode(dict(query, limit=1, module=module['key']))}")["module"]
                if sum(detail["counts"].values()) != len(detail["knowledge"]):
                    raise ValueError(f"{module['key']} 的知识统计与可见条目不一致")
                modules.append({
                    "key": module["key"], "title": module["title"], "depth": module.get("depth"),
                    "availability": module["availability"], "counts": detail["counts"],
                    "missingTypes": [kind for kind in TYPES_TO_REVIEW if not detail["counts"].get(kind)],
                    "menuTemplates": len(detail["menus"]), "guides": len(detail.get("guides", [])),
                    "dependencyEdges": len(detail["dependencies"]), "statedGaps": detail["gaps"],
                    "inapplicable": detail.get("inapplicable", {}),
                })
        topics.append({
            "key": topic["key"], "title": topic["title"], "cards": topic["count"],
            "nodesByLevel": dict(Counter(node.get("level") or "UNSPECIFIED" for node in nodes)),
            "plannedNodes": [{key: node.get(key) for key in ("key", "parentKey", "label", "level", "domain")}
                             for node in nodes if node["status"] == "PLANNED"],
            "modules": modules,
        })
    if client.get("/home")["release"] != head:
        raise RuntimeError("统计期间发行已变化，请按新发行重新执行")
    result = {"release": release, "mysqlManifestCards": cards, "topics": topics}
    if check_matrix:
        matrix = client.get("/manage/module-completeness", f"/manage/module-completeness?release={sequence}")
        expected = {m["key"]: m for t in topics for m in t["modules"]}
        assert matrix["release"]["sequence"] == sequence and matrix["topics"] == len(topics)
        assert set(expected) == {m["key"] for m in matrix["modules"]}
        assert matrix["plannedNodes"] == sum(len(t["plannedNodes"]) for t in topics)
        for row in matrix["modules"]:
            module = expected[row["key"]]
            assert row["knowledge"] == sum(module["counts"].values()), row["key"]
            by_key = {s["key"]: s for s in row["sections"]}
            for key, count in {**module["counts"], "MENU": module["menuTemplates"],
                               "DEPENDENCIES": module["dependencyEdges"]}.items():
                if key in by_key:
                    assert by_key[key]["count"] == count, (row["key"], key)
            assert row["coreEmpty"] == sum(
                by_key[key]["count"] == 0 and key not in module["inapplicable"]
                for key in ("SCENARIO", "FUNCTION", "MENU", "UX_PATTERN")
            ), row["key"]
        result["matrix"] = matrix
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--release", type=int)
    parser.add_argument("--compose-project")
    parser.add_argument("--check-matrix", action="store_true")
    args = parser.parse_args()
    result = inventory(args.release, args.compose_project, args.check_matrix)
    args.out.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n")
    topics = result["topics"]
    modules = [module for topic in topics for module in topic["modules"]]
    print(f"发行 {result['release']['sequence']}，MySQL 清单 {result['mysqlManifestCards']}，"
          f"专题 {len(topics)}，模块 {len(modules)}，待建节点 {sum(len(t['plannedNodes']) for t in topics)}")
    print("模块, 菜单缺口, 各类型直接引用缺口")
    print(len(modules), sum(not m["menuTemplates"] for m in modules),
          dict(Counter(kind for m in modules for kind in m["missingTypes"])))
    if args.check_matrix:
        rows = result["matrix"]["modules"]
        print("核心四项中两项及以上为空", sum(m["coreEmpty"] >= 2 for m in rows))
        print("完成度", dict(Counter(m["status"] for m in rows)))
        print("栏目核对", dict(Counter(s["state"] for m in rows for s in m["sections"])))


if __name__ == "__main__":
    main()
