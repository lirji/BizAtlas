"""Package the research images registered by one exact V1 release for local migration."""

import argparse
import hashlib
import json
import re
import shutil
from pathlib import Path


DATA = Path(__file__).resolve().parents[2] / "knowledge-data"
IMAGE_ROOT = DATA / "illustrations"
ASSET_ID = re.compile(r"[a-z][a-z0-9-]{1,60}-v[1-9][0-9]{0,3}")
REFERENCE = re.compile(r"([a-z][a-z0-9-]*(?:\.[a-z][a-z0-9-]*)+)@([1-9][0-9]{0,9})")
MAX_ASSETS = 1000
MAX_IMAGE_BYTES = 8 * 1024 * 1024
PNG_SIGNATURE = b"\x89PNG\r\n\x1a\n"


def export(sequence, output):
    plans = json.loads((DATA / "releases.json").read_bytes())
    plan = next((item for item in plans if item["sequence"] == sequence), None)
    reading = (plan.get("design") or {}).get("reading") if plan else None
    if not reading:
        raise ValueError("发行没有登记固定阅读素材")

    assets = []
    files = {}
    for exact_reference, record in json.loads((DATA / reading).read_bytes()).items():
        illustration = (record.get("example") or {}).get("illustration")
        if not illustration or (illustration.get("provenance"), illustration.get("reuse")) != (
                "ORIGINAL", "AUTHORIZED_RESEARCH"):
            continue
        asset_id = illustration["assetId"]
        reference = REFERENCE.fullmatch(exact_reference)
        if not ASSET_ID.fullmatch(asset_id) or reference is None:
            raise ValueError("阅读素材或关联知识缺少精确版本")
        source = IMAGE_ROOT / (asset_id + ".png")
        if source.is_symlink():
            raise ValueError("阅读素材须来自登记的原始文件")
        with source.open("rb") as stream:
            payload = stream.read(MAX_IMAGE_BYTES + 1)
        if len(payload) > MAX_IMAGE_BYTES or not payload.startswith(PNG_SIGNATURE):
            raise ValueError("阅读素材不符合参考 PNG 约定")
        digest = hashlib.sha256(payload).hexdigest()
        knowledge_id, version = reference.groups()
        assets.append({"sequence": sequence, "knowledgeId": knowledge_id, "version": int(version),
                       "assetId": asset_id, "sha256": digest})
        files[digest] = source

    manifest = json.dumps({"assets": assets}, ensure_ascii=False, sort_keys=True).encode()
    if not assets or len(assets) > MAX_ASSETS or len(manifest) > 128_000:
        raise ValueError("参考素材超出可迁移清单范围")
    output.mkdir(mode=0o700)
    payload_dir = output / "objects"
    payload_dir.mkdir()
    for digest, source in files.items():
        destination = payload_dir / (digest + ".png")
        shutil.copyfile(source, destination)
        if hashlib.sha256(destination.read_bytes()).hexdigest() != digest:
            raise ValueError("原始素材在导出期间发生了变化")
    (output / "manifest.json").write_bytes(manifest)
    return {"sequence": sequence, "references": len(assets), "objects": len(files),
            "manifestSha256": hashlib.sha256(manifest).hexdigest()}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("sequence", type=int)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    try:
        print(json.dumps(export(args.sequence, args.output), ensure_ascii=False))
    except (OSError, ValueError, KeyError) as failure:
        parser.error(str(failure))


if __name__ == "__main__":
    main()
