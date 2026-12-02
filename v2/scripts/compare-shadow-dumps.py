"""Compare logical MySQL dumps from an isolated restore without printing the row contents."""

import argparse
import gzip
import hashlib
import json
import re
from pathlib import Path

CREATE = re.compile(rb"^CREATE TABLE `([a-zA-Z0-9_]+)` ")
INSERT = re.compile(rb"^INSERT INTO `([a-zA-Z0-9_]+)` VALUES ")


def logical_digest(path):
    tables = {}
    with gzip.open(path, "rb") as dump:
        current_ddl = None
        for line in dump:
            declaration = CREATE.match(line)
            if declaration:
                name = declaration.group(1).decode("ascii")
                if name in tables:
                    raise ValueError(f"备份重复声明表 {name}")
                current_ddl = hashlib.sha256()
                tables[name] = (current_ddl, [])
            if current_ddl is not None:
                current_ddl.update(line)
                if line.rstrip().endswith(b";"):
                    current_ddl = None
                continue
            values = INSERT.match(line)
            if values:
                name = values.group(1).decode("ascii")
                if name not in tables:
                    raise ValueError(f"缺少表 {name} 的完整 DDL")
                tables[name][1].append(hashlib.sha256(line[values.end():]).digest())
    if not {"account", "release_manifest", "release_head", "knowledge_version", "project", "content_task"}.issubset(tables):
        raise ValueError("备份缺少 BizAtlas 的权威基础表")
    return {name: {"ddlSha256": ddl.hexdigest(), "insertBatches": len(rows),
                   "orderedDataSha256": hashlib.sha256(b"".join(rows)).hexdigest()}
            for name, (ddl, rows) in sorted(tables.items())}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("restored", type=Path)
    options = parser.parse_args()
    original, target = logical_digest(options.source), logical_digest(options.restored)
    different = [name for name in sorted(original.keys() | target.keys()) if original.get(name) != target.get(name)]
    print(json.dumps({"tables": len(original), "comparedTables": list(original), "differentTables": different}, ensure_ascii=False))
    if different:
        raise SystemExit(1)


if __name__ == "__main__":
    main()
