"""Inventory the current readable release against its real MySQL manifest."""

import argparse
import json
from collections import Counter
from pathlib import Path
from urllib.parse import urlencode

from verify_mvp import ENVFILE, Http, LocalMysql

TYPES_TO_REVIEW = ("SCENARIO", "FUNCTION", "UX_PATTERN", "RULE", "FLOW", "METRIC", "CASE", "CHECK")


def inventory():
    client = Http()
    password = next(line.split("=", 1)[1] for line in ENVFILE.read_text().splitlines()
                    if line.startswith("BIZATLAS_LOCAL_PASSWORD="))
    token = client.get("/session/csrf")
    client.call("POST", "/session", data={"username": "owner", "password": password},
                headers={token["headerName"]: token["token"]})
    home = client.get("/home")
    release = home["release"]
    sequence = release["sequence"]
    manifest, cards = LocalMysql().rows(
        "SELECT JSON_ARRAY(m.sequence_no,COUNT(c.version_id)) "
        "FROM release_head h JOIN release_manifest m ON m.id=h.manifest_id "
        "LEFT JOIN release_card c ON c.manifest_id=m.id "
        "WHERE h.channel='EXPLORE' GROUP BY m.id, m.sequence_no"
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
                })
        topics.append({
            "key": topic["key"], "title": topic["title"], "cards": topic["count"],
            "nodesByLevel": dict(Counter(node.get("level") or "UNSPECIFIED" for node in nodes)),
            "plannedNodes": [{key: node.get(key) for key in ("key", "parentKey", "label", "level", "domain")}
                             for node in nodes if node["status"] == "PLANNED"],
            "modules": modules,
        })
    if client.get("/home")["release"] != release:
        raise RuntimeError("统计期间发行已变化，请按新发行重新执行")
    return {"release": release, "mysqlManifestCards": cards, "topics": topics}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, required=True)
    args = parser.parse_args()
    result = inventory()
    args.out.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n")
    topics = result["topics"]
    modules = [module for topic in topics for module in topic["modules"]]
    print(f"发行 {result['release']['sequence']}，MySQL 清单 {result['mysqlManifestCards']}，"
          f"专题 {len(topics)}，模块 {len(modules)}，待建节点 {sum(len(t['plannedNodes']) for t in topics)}")
    print("模块, 菜单缺口, 各类型直接引用缺口")
    print(len(modules), sum(not m["menuTemplates"] for m in modules),
          dict(Counter(kind for m in modules for kind in m["missingTypes"])))


if __name__ == "__main__":
    main()
