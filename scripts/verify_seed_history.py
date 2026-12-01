"""Check that the inputs hashed by Java still describe the same historical releases."""
import json
import subprocess
import sys
from functools import lru_cache
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DATA = "knowledge-data/"
TERMS = "backend/src/main/resources/terms.json"


@lru_cache(maxsize=None)
def read(path, revision=None):
    if revision:
        raw = subprocess.check_output(["git", "show", f"{revision}:{path}"], cwd=ROOT)
        return json.loads(raw)
    return json.loads((ROOT / path).read_bytes())


def inputs(plan, revision):
    yield "catalog", read(DATA + plan["catalog"], revision)
    yield "sources", read(DATA + plan["sources"], revision)
    yield "terms", read(TERMS, revision)
    for batch in plan["batches"]:
        yield f"batch {batch}", read(DATA + f"{batch}/batch.json", revision)
    for package in plan["packages"]:
        yield f"package {package}", read(DATA + f"packages/{package}", revision)
    design = {key: read(DATA + filename, revision) for key, filename in plan.get("design", {}).items()}
    if design:
        yield "design", design


def equivalent(before, after):
    # 对象键序参与 Java 的 JSON 序列化摘要，源文件路径与排版可随历史归档改变。
    return json.dumps(before, ensure_ascii=False, separators=(",", ":")) == json.dumps(
        after, ensure_ascii=False, separators=(",", ":")
    )


def main():
    requested = sys.argv[1] if len(sys.argv) > 1 else "HEAD"
    base = requested if requested.strip("0") else "origin/main"
    if not requested.strip("0"):
        base = subprocess.check_output(["git", "merge-base", "HEAD", base], cwd=ROOT, text=True).strip()
    previous = read(DATA + "releases.json", base)
    current = read(DATA + "releases.json")
    if len(current) < len(previous):
        raise SystemExit("历史发行不可删除。")
    for old, new in zip(previous, current):
        release = old["sequence"]
        if new["sequence"] != release:
            raise SystemExit(f"历史发行序号改变 R{release}")
        old_inputs, new_inputs = list(inputs(old, base)), list(inputs(new, None))
        if len(old_inputs) != len(new_inputs):
            raise SystemExit(f"历史发行组成改变 R{release}")
        for (label, before), (_, after) in zip(old_inputs, new_inputs, strict=True):
            if not equivalent(before, after):
                raise SystemExit(f"历史发行输入改变 R{release} · {label}")
    print(f"PASS: R1–R{previous[-1]['sequence']} 的历史发行输入保持一致")


if __name__ == "__main__":
    main()
