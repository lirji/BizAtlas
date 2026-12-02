"""Export the authorized exact relationships of a V1 reference card for a local graph projection."""

import argparse
import hashlib
import json
import os
import re
from pathlib import Path
from urllib.parse import quote, urlencode, urlsplit
from urllib.request import HTTPCookieProcessor, Request, build_opener


def precise_ref(value):
    if value["workspace"] != "reference" or type(value["version"]) is not int or value["version"] < 1:
        raise ValueError("只接受参考空间的精确知识和关系版本")
    return f'{value["id"]}@{value["version"]}'


def export(args):
    service = urlsplit(args.origin)
    if (service.scheme != "http" or service.hostname != "127.0.0.1" or service.username or service.password
            or service.path not in ("", "/") or service.query or service.fragment):
        raise ValueError("本地迁移工具只接受明确的 V1 回环入口")
    match = re.fullmatch(r"([a-z0-9.-]{1,191})@([1-9][0-9]{0,9})", args.root)
    if not match or args.sequence < 1:
        raise ValueError("需要精确发行和根卡片版本")
    service_url = args.origin.rstrip("/") + "/api/v1"
    client = build_opener(HTTPCookieProcessor())

    with client.open(service_url + "/session/csrf", timeout=12) as response:
        csrf = json.load(response)
    credentials = json.dumps({"username": "reader", "password": os.environ["BIZATLAS_READER_PASSWORD"]}).encode()
    login = Request(service_url + "/session", data=credentials,
                    headers={"Content-Type": "application/json", csrf["headerName"]: csrf["token"]})
    with client.open(login, timeout=12) as response:
        if response.status != 200:
            raise RuntimeError("参考空间读权限验证失败")

    root, version = match.groups()
    path = f"/knowledge/{quote(root)}/versions/{version}/relations"
    query = {"workspace": "reference", "release": args.sequence, "direction": "OUT", "depth": args.depth, "limit": 50}
    edges, nodes = {}, {}
    for _ in range(15):
        with client.open(service_url + path + "?" + urlencode(query), timeout=20) as response:
            page = json.load(response)
        if (page["release"]["workspace"], page["release"]["channel"], page["release"]["sequence"]) != (
                "reference", "EXPLORE", args.sequence):
            raise ValueError("V1 回执中的工作空间、频道或发行发生变化")
        for edge in page["items"]:
            identity, source, target = (precise_ref(edge[field]) for field in ("ref", "source", "target"))
            nodes.setdefault(source, edge["sourceTitle"])
            nodes.setdefault(target, edge["targetTitle"])
            details = {"type": edge["type"], "declaredLevel": edge["declaredLevel"],
                       **{key: edge.get(key) for key in ("reason", "conditions", "strength")}}
            if identity in edges:
                raise ValueError("V1 返回重复的精确关系")
            edges[identity] = {"ref": identity, "source": source, "target": target, **details}
        if not page["nextCursor"]:
            break
        query["cursor"] = page["nextCursor"]
    else:
        raise ValueError("参考图谱导出超过分页预算")
    if args.root not in nodes or not edges:
        raise ValueError("精确根卡片没有可投影的出向关系")
    return {"release": page["release"], "root": args.root, "maxDepth": args.depth,
            "nodes": [{"ref": ref, "title": nodes[ref]} for ref in sorted(nodes)],
            "edges": [edges[ref] for ref in sorted(edges)]}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("sequence", type=int)
    parser.add_argument("root")
    parser.add_argument("output", type=Path)
    parser.add_argument("--origin", default="http://127.0.0.1:15173")
    parser.add_argument("--depth", type=int, choices=(1, 2, 3), default=2)
    args = parser.parse_args()
    snapshot = export(args)
    raw = json.dumps(snapshot, ensure_ascii=False, separators=(",", ":"), sort_keys=True).encode()
    artifact = {**snapshot, "graphSha256": hashlib.sha256(raw).hexdigest()}
    args.output.write_text(json.dumps(artifact, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f'R{args.sequence} {args.root} · {len(snapshot["nodes"])} 节点 · {len(snapshot["edges"])} 精确关系')


if __name__ == "__main__":
    main()
