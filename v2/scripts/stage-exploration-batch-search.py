"""预装已核准的 Authority 隔离全文输入，并逐条回读候选索引。"""

import argparse
import hashlib
from importlib import import_module
import json
from pathlib import Path
import re
import subprocess

rebuild = import_module("rebuild-reference-cards")
MAX_ARTIFACT_BYTES = 40 * 1024 * 1024
HASH = re.compile(r"[a-f0-9]{64}")
LABEL = "io.bizatlas.purpose"
ISOLATED_PURPOSES = frozenset({"batch-rehearsal", "product-next-isolation"})


def isolated_origin(context, container_name):
    """用 Docker 配置核对隔离目标，命令不接受裸搜索地址。"""
    if not container_name.startswith("bizatlas-v2-"):
        raise ValueError("需要具名的 BizAtlas V2 隔离容器")
    host = subprocess.check_output(
        ["docker", "context", "inspect", context, "--format", "{{.Endpoints.docker.Host}}"], text=True, timeout=10,
    ).strip()
    if not host.startswith("unix://"):
        raise ValueError("隔离预装只使用本机 Docker")
    info, = json.loads(subprocess.check_output(
        ["docker", "--context", context, "inspect", "--type", "container", container_name], timeout=10,
    ))
    labels = info["Config"]["Labels"]
    port, = info["NetworkSettings"]["Ports"]["9200/tcp"]
    if (labels.get(LABEL) not in ISOLATED_PURPOSES or port["HostIp"] != "127.0.0.1"
            or labels.get("com.docker.compose.project", "") == "bizatlas-v2-formal"
            or not info["State"]["Running"]):
        raise ValueError("目标需为本机回环且已标记为隔离预装的 Elasticsearch")
    return f"http://127.0.0.1:{int(port['HostPort'])}"


def canonical(row):
    return json.dumps(row, sort_keys=True, ensure_ascii=False, separators=(",", ":"), allow_nan=False).encode() + b"\n"


class Snapshot:
    """实现已验证权威分页的读取形状，使候选和已发布重建共用全文映射。"""

    def __init__(self, sequence, epoch, rows):
        self.sequence = sequence
        self.epoch = epoch
        self.rows = rows
        self.position = 0

    def page(self, after, epoch):
        rows = self.rows[self.position:self.position + rebuild.PAGE_SIZE]
        self.position += len(rows)
        return self.epoch, rows, sum(len(canonical(row)) for row in rows)


def documents_for(path, approved_sha):
    with path.open("rb") as source:
        data = source.read(MAX_ARTIFACT_BYTES + 1)
    if len(data) > MAX_ARTIFACT_BYTES:
        raise ValueError("隔离装配回执超出字节预算")
    artifact = json.loads(data)
    seq, epoch = artifact["candidateRelease"], artifact["basePolicyEpoch"]
    proof, rows = artifact["projectionInputs"]["search"], artifact["searchRows"]
    digest = hashlib.sha256()
    if (artifact["sha256"] != approved_sha or not HASH.fullmatch(approved_sha)
            or type(seq) is not int or not 1 <= seq < 1_000_000_000
            or type(epoch) is not int or epoch < 1
            or not isinstance(rows, list) or not 1 <= len(rows) <= 50_000):
        raise ValueError("批次摘要、发行、策略修订或候选数量不符")
    for row in rows:
        digest.update(canonical(row))
    sha = digest.hexdigest()
    if proof != {"count": len(rows), "sha256": sha}:
        raise ValueError("候选全文输入与权威装配摘要不符")
    _, _, documents = rebuild.source_documents(Snapshot(seq, epoch, rows), len(rows))
    return seq, epoch, sha, documents


def stage(engine, sequence, epoch, approved_sha, input_sha, documents):
    index = f"bizatlas-v2-reference-batch-stage-r{sequence}-{epoch}-{approved_sha[:16]}-{input_sha[:16]}"
    existing = engine.send("GET", f"/{index}/_settings", missing=True)
    if existing:
        if existing[index]["settings"]["index"]["blocks"].get("write") != "true":
            raise ValueError("已有候选索引须为只读状态")
        result = rebuild.verify_documents(engine, index, documents)
    else:
        result = rebuild.install_documents(engine, index, documents)
    aliases = engine.send("GET", f"/{index}/_alias")
    if aliases[index]["aliases"]:
        raise ValueError("候选索引需要保持无公开别名")
    return {"index": index, "sequence": sequence, "basePolicyEpoch": epoch, "batchSha256": approved_sha,
            "inputSha256": input_sha, "documents": len(documents), "readbackSha256": result, "replayed": bool(existing)}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--artifact", type=Path, required=True)
    parser.add_argument("--batch-sha256", required=True)
    parser.add_argument("--docker-context", required=True)
    parser.add_argument("--container", required=True)
    args = parser.parse_args()
    try:
        inputs = documents_for(args.artifact, args.batch_sha256)
        engine = rebuild.Elasticsearch(isolated_origin(args.docker_context, args.container))
        sequence, epoch, input_sha, documents = inputs
        print(json.dumps(stage(engine, sequence, epoch, args.batch_sha256, input_sha, documents), ensure_ascii=False))
    except (OSError, KeyError, RuntimeError, ValueError, TypeError, subprocess.SubprocessError) as failure:
        parser.exit(2, f"{failure}\n")


if __name__ == "__main__":
    main()
