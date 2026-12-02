"""Export only reproducible reference catalog metadata for an exact V1 release."""

import argparse
import hashlib
import json
from pathlib import Path

DATA = Path(__file__).resolve().parents[2] / "knowledge-data"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("sequence", type=int)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()

    plans = json.loads((DATA / "releases.json").read_bytes())
    plan = next((item for item in plans if item["sequence"] == args.sequence), None)
    if plan is None:
        parser.error("发行编号未登记")
    raw = (DATA / plan["catalog"]).read_bytes()
    catalog = json.loads(raw)
    modules = [
        {"topic": topic, "key": module["key"], "title": module["title"],
         "summary": module.get("definition") or module.get("description") or catalog_topic["scope"]}
        for topic, catalog_topic in catalog["topics"].items()
        for group in catalog_topic["moduleGroups"]
        for module in group["modules"]
    ]
    document = {"sequence": args.sequence, "sourceSha256": hashlib.sha256(raw).hexdigest(), "modules": modules}
    args.output.write_text(json.dumps(document, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"R{args.sequence} 导出 {len(modules)} 个参考目录模块")


if __name__ == "__main__":
    main()
