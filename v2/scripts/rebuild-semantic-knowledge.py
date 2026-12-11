"""装载精确发行的独立语义索引。只生成本地批准文件明确列出的段落。"""

import argparse
from datetime import datetime, timezone
from hashlib import sha256
from importlib import import_module
import json
import math
import os
from pathlib import Path
import re
from secrets import token_hex
import subprocess
import sys
from urllib.parse import urlsplit

from reference_elasticsearch import Elasticsearch

rebuild = import_module("rebuild-reference-cards")
MAX_APPROVAL_BYTES = 4 * 1024 * 1024
MAX_CHUNKS = 12
CHUNKING = "title-body-480-v1"
CHUNK_WIDTHS = {CHUNKING: 480, "title-body-256-v1": 256}
PROFILE = re.compile(r"[a-f0-9]{64}")
NAMESPACE = re.compile(r"[a-z0-9][a-z0-9-]{0,23}")
INDEX_PREFIX = "bizatlas-v2-semantic-"
RECEIPT_FIELDS = ("workspace", "sequence", "policyEpoch", "profileSha256", "knowledgeId", "version",
                  "inputSha256", "textSha256", "ordinal")
ENV = "BIZATLAS_V2_SEARCH_SEMANTIC_"


def digest(value):
    return sha256(value.encode()).hexdigest()


def profile(env):
    model = env.get(ENV + "MODEL", "text-embedding-3-small")
    revision = env.get(ENV + "REVISION", "")
    dims = int(env.get(ENV + "DIMENSIONS", "1536"))
    chunking = env.get(ENV + "CHUNKING", CHUNKING)
    origin = env.get(ENV + "ORIGIN", "https://api.openai.com")
    parsed = urlsplit(origin)
    maxima = {"text-embedding-3-small": 1536, "text-embedding-3-large": 3072}
    region = {"api.openai.com": "global", "eu.api.openai.com": "eu", "127.0.0.1": "fixture"}.get(parsed.hostname)
    canonical = f"http://127.0.0.1:{parsed.port}" if region == "fixture" else f"https://{parsed.hostname}"
    if (region is None or origin != canonical or region == "fixture" and not parsed.port
            or chunking not in CHUNK_WIDTHS or not 1 <= dims <= maxima.get(model, 0) or not re.fullmatch("[a-z0-9][a-z0-9.-]{0,63}", revision)):
        raise ValueError("语义索引配置未声明有效区域、模型、配置版本和向量维数")
    return digest("|".join(("openai", origin, model, revision, str(dims), chunking))), dims, region


def selected_chunks(documents, locators, chunking):
    """生成实际出站文本供本地审批，已批准构建也使用同样的分片。"""
    pending = set(locators)
    width = CHUNK_WIDTHS[chunking]
    for doc in documents.values():
        title = doc["title"].strip()
        body = doc["indexedText"].strip()
        for ordinal, offset in enumerate(range(0, max(1, len(body)), width)):
            if ordinal >= MAX_CHUNKS:
                break
            locator = f'{doc["knowledgeId"]}@{doc["version"]}#{ordinal}'
            if locator not in pending:
                continue
            pending.remove(locator)
            text = "\n".join(filter(None, (title, body[offset:offset + width].strip())))
            yield locator, ordinal, text, doc
    if pending:
        raise ValueError("选择的段落未完整匹配当前精确发行")


def chunks(documents, approval, profile_sha, chunking):
    """同时使用 Authority 精确内容摘要和生成内容摘要，正文有变化时重算对应向量。"""
    result = {}
    for locator, ordinal, text, doc in selected_chunks(documents, approval, chunking):
        text_sha = digest(text)
        if not text or approval[locator] != text_sha:
            raise ValueError("获准段落与当前权威投影摘要不一致")
        identity = digest("|".join((profile_sha, locator, doc["inputSha256"], text_sha)))
        data = {field: doc[field] for field in ("workspace", "sequence", "policyEpoch", "knowledgeId", "version", "inputSha256")}
        data.update(profileSha256=profile_sha, textSha256=text_sha, ordinal=ordinal)
        result[identity] = (locator, text, data)
    if not result:
        raise ValueError("未批准任何语义段落")
    return result


def write_review(path, documents, locators, review, verify_current):
    """私有审阅文件只包含明确选定的精确分片，不能直接作为调用授权。"""
    entries = []
    for locator, _, text, doc in selected_chunks(documents, locators, review["chunking"]):
        if not text:
            raise ValueError("审阅段落不能为空")
        entries.append({"locator": locator, "textSha256": digest(text), "inputSha256": doc["inputSha256"], "text": text})
    if not entries or verify_current():
        raise ValueError("权威装载范围在审阅期间发生变化，或未选定段落")
    content = json.dumps({**review, "chunks": entries}, ensure_ascii=False, indent=2) + "\n"
    with os.fdopen(os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), "w", encoding="utf-8") as stream:
        stream.write(content)


def mapping(profile_sha, dimensions, chunking):
    indexes = {field: {"type": "keyword"} for field in RECEIPT_FIELDS}
    for key, value in {"sequence": "long", "policyEpoch": "long", "version": "long", "ordinal": "integer"}.items():
        indexes[key] = {"type": value}
    indexes["vector"] = {"type": "dense_vector", "dims": dimensions, "index": True, "similarity": "cosine",
                         "index_options": {"type": "hnsw"}}
    return {"settings": {"number_of_shards": 1, "number_of_replicas": 0, "index.mapping.exclude_source_vectors": False},
            "mappings": {"dynamic": "strict", "_meta": {"profileSha256": profile_sha, "chunking": chunking},
                         "properties": indexes}}


def ensure_mapping(engine, index, profile_sha, dimensions, chunking):
    current = engine.send("GET", f"/{index}/_mapping")[index]["mappings"]
    expected = mapping(profile_sha, dimensions, chunking)["mappings"]
    vector = current.get("properties", {}).get("vector", {})
    if (current.get("_meta") != expected["_meta"] or vector.get("type") != "dense_vector"
            or vector.get("dims") != dimensions or vector.get("similarity") != "cosine"
            or vector.get("index") is not True or vector.get("index_options", {}).get("type") != "hnsw"):
        raise ValueError("待使用的向量索引与本次模型空间不一致")


def check_vector(vector, dimensions):
    if (not isinstance(vector, list) or len(vector) != dimensions
            or not all(type(value) in (float, int) and math.isfinite(value) and abs(value) <= 1e9 for value in vector)
            or not any(vector)):
        raise ValueError("向量维数、分量或范数无效")
    return vector


def old_vectors(engine, reuse, identities):
    if not reuse:
        return {}
    response = engine.send("POST", f"/{reuse}/_mget", {"ids": identities})["docs"]
    if len(response) != len(identities) or any(row.get("_id") != key for row, key in zip(response, identities, strict=True)):
        raise ValueError("增量向量索引未返回完整的精确回读")
    return {row["_id"]: row["_source"] for row in response if row.get("found")}


class Embedder:
    """以受控子进程共用 Java 的付费调用控制，出错时保留原别名。"""

    def __init__(self, jar, profile_sha, dimensions):
        self.jar = jar
        self.profile_sha = profile_sha
        self.dimensions = dimensions
        self.process = None

    def stop(self):
        if self.process is not None:
            self.process.terminate()
            try:
                self.process.wait(timeout=4)
            except subprocess.TimeoutExpired:
                self.process.kill()
                self.process.wait(timeout=3)
            self.process.stdin.close()
            self.process.stdout.close()

    def __call__(self, sequence, locator, text):
        if self.process is None:
            if os.environ.get(ENV + "BUILD_ENABLED") != "true":
                raise ValueError("未启用向量构建，无法补齐缺失向量")
            self.process = subprocess.Popen(["java", "-jar", str(self.jar), "embed-search-documents"],
                                            stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True, encoding="utf-8")
        self.process.stdin.write(json.dumps({"sequence": sequence, "locator": locator, "text": text}, ensure_ascii=False) + "\n")
        self.process.stdin.flush()
        reply = json.loads(self.process.stdout.readline(192 * 1024))
        if reply.get("profileSha256") != self.profile_sha:
            raise ValueError("生成向量的配置摘要与索引不符")
        return check_vector(reply.get("vector"), self.dimensions)


def install(engine, index, records, profile_sha, dimensions, chunking, reuse, identify_current, embed):
    engine.send("PUT", f"/{index}", mapping(profile_sha, dimensions, chunking))
    reused = 0
    identifiers = list(records)
    for start in range(0, len(identifiers), rebuild.PAGE_SIZE):
        identify_current()
        keys = identifiers[start:start + rebuild.PAGE_SIZE]
        installed = old_vectors(engine, reuse, keys)
        operations = []
        for key in keys:
            locator, text, metadata = records[key]
            prior = installed.get(key, {})
            stable_fields = set(RECEIPT_FIELDS) - {"sequence", "policyEpoch"}
            if prior and all(prior.get(field) == metadata[field] for field in stable_fields):
                vector = check_vector(prior.get("vector"), dimensions)
                reused += 1
            else:
                vector = embed(metadata["sequence"], locator, text)
            operations.extend(({"create": {"_id": key}}, {**metadata, "vector": vector}))
        payload = "".join(json.dumps(operation, ensure_ascii=False, allow_nan=False) + "\n" for operation in operations).encode()
        receipt = engine.send("POST", f"/{index}/_bulk", payload, ndjson=True)
        if receipt.get("errors") or len(receipt["items"]) != len(keys):
            raise ValueError("语义索引批次写入未得到逐条确认")
    engine.send("PUT", f"/{index}/_block/write")
    engine.send("POST", f"/{index}/_refresh")
    verify_index(engine, index, records, profile_sha, dimensions, chunking)
    return reused


def verify_index(engine, index, records, profile_sha, dimensions, chunking):
    ensure_mapping(engine, index, profile_sha, dimensions, chunking)
    settings = engine.send("GET", f"/{index}/_settings")[index]["settings"]["index"]
    if settings.get("blocks", {}).get("write") != "true":
        raise ValueError("只读校验前必须冻结向量物理索引")
    if engine.send("GET", f"/{index}/_count")["count"] != len(records):
        raise ValueError("语义索引记录数与批准段落不符")
    identities = list(records)
    for start in range(0, len(identities), rebuild.PAGE_SIZE):
        keys = identities[start:start + rebuild.PAGE_SIZE]
        installed = old_vectors(engine, index, keys)
        for key in keys:
            source = installed.get(key, {})
            if any(source.get(field) != records[key][2][field] for field in RECEIPT_FIELDS):
                raise ValueError("语义索引回读发行、策略、引用和内容摘要不符")
            check_vector(source.get("vector"), dimensions)


def activate(engine, alias, index, previous):
    actions = [{"remove": {"index": old, "alias": alias, "must_exist": True}} for old in previous]
    actions.append({"add": {"index": index, "alias": alias, "is_write_index": True}})
    response = engine.send("POST", "/_aliases", {"actions": actions})
    if not response.get("acknowledged") or response.get("errors") or set(engine.send("GET", f"/_alias/{alias}")) != {index}:
        raise ValueError("未确认语义索引别名切换")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    if sys.version_info < (3, 11):
        parser.error("语义索引重建需要 Python 3.11 或更新版本")
    parser.add_argument("--origin")
    parser.add_argument("--authority", required=True)
    parser.add_argument("--namespace", required=True)
    parser.add_argument("--sequence", required=True, type=int)
    parser.add_argument("--expected", required=True, type=int)
    parser.add_argument("--jar", type=Path)
    parser.add_argument("--review-locator", action="append", metavar="ID@VERSION#ORDINAL",
                        help="只从权威投影提取指定段落供本地审阅，可重复指定")
    parser.add_argument("--review-output", type=Path, help="写入私有的新 JSON 审阅文件")
    parser.add_argument("--reuse-index", help="复用同配置已冻结索引中的相同段落")
    parser.add_argument("--restore-index", help="回切同发行、当前策略及同配置下对账一致的物理索引")
    parser.add_argument("--activate", action="store_true", help="安装后切换当前配置的精确发行读别名")
    args = parser.parse_args()
    if (not NAMESPACE.fullmatch(args.namespace) or not 1 <= args.sequence <= 0xFFFF_FFFF
            or not 1 <= args.expected <= 50_000 or args.restore_index and (args.reuse_index or not args.activate)):
        parser.error("需要独立命名空间、精确发行和有界装载范围")
    if args.review_locator:
        if (not args.review_output or len(args.review_locator) > 32
                or len(set(args.review_locator)) != len(args.review_locator)
                or args.origin or args.jar or args.reuse_index or args.restore_index or args.activate):
            parser.error("审阅只接受最多 32 个互异的段落及一个新文件，不执行索引操作")
    elif args.review_output or not args.origin or not args.jar:
        parser.error("构建语义索引需要 --origin 和 --jar，审阅必须指定段落")
    profile_sha, dimensions, region = profile(os.environ)
    chunking = os.environ.get(ENV + "CHUNKING", CHUNKING)
    alias = f"{INDEX_PREFIX}{args.namespace}-r{args.sequence}-{profile_sha[:16]}"
    physical_pattern = rf"{re.escape(INDEX_PREFIX + args.namespace)}-r[1-9][0-9]{{0,9}}-{profile_sha[:16]}-[a-f0-9]{{12}}"
    restore_pattern = re.escape(alias) + r"-[a-f0-9]{12}"
    if (args.reuse_index and not re.fullmatch(physical_pattern, args.reuse_index)
            or args.restore_index and not re.fullmatch(restore_pattern, args.restore_index)):
        parser.error("复用或回切索引必须属于当前语义命名空间与模型配置")
    authority = rebuild.Authority(args.authority, args.sequence)
    epoch, last_key, documents = rebuild.source_documents(authority, args.expected)
    if args.review_locator:
        review = {"sequence": args.sequence, "policyEpoch": epoch, "profileSha256": profile_sha,
                  "dimensions": dimensions, "region": region, "chunking": chunking}
        write_review(args.review_output, documents, args.review_locator, review,
                     lambda: authority.page(last_key, epoch)[1])
        return
    approval_file = Path(os.environ[ENV + "APPROVAL"])
    credential = os.environ["BIZATLAS_V2_SEARCH_OPENAI_API_KEY"]
    if not re.fullmatch(r"[A-Za-z0-9._-]{8,512}", credential) or credential.startswith("fixture-") != (region == "fixture"):
        raise ValueError("语义索引额度授权需要与环境相符的供应商凭据")

    def current_approval():
        with approval_file.open("rb") as stream:
            raw = stream.read(MAX_APPROVAL_BYTES + 1)
        if len(raw) > MAX_APPROVAL_BYTES:
            raise ValueError("语义构建授权超出读取预算")
        grant = json.loads(raw)
        approved = grant["document"][str(args.sequence)]
        now = datetime.now(timezone.utc)
        if (grant["provider"] != "openai" or grant["region"] != region or grant["profileSha256"] != profile_sha
                or grant["credentialSha256"] != digest(credential) or not datetime.fromisoformat(grant["notBefore"]) <= now < datetime.fromisoformat(grant["expiresAt"])
                or not isinstance(approved, dict) or not all(PROFILE.fullmatch(value) for value in approved.values())):
            raise ValueError("向量构建授权与目标发行、供应商或模型配置不符，或已失效")
        return grant["grantId"], approved

    approval_binding = current_approval()
    records = chunks(documents, approval_binding[1], profile_sha, chunking)

    def identify_current():
        if current_approval() != approval_binding or authority.page(last_key, epoch)[1]:
            raise ValueError("授权、权威全文末尾、策略版本或装载范围发生变化")

    engine = Elasticsearch(args.origin)
    previous = engine.send("GET", f"/_alias/{alias}", missing=True)
    index = args.restore_index or f"{alias}-{token_hex(6)}"
    if args.restore_index:
        verify_index(engine, index, records, profile_sha, dimensions, chunking)
        reused = len(records)
    else:
        if args.reuse_index:
            ensure_mapping(engine, args.reuse_index, profile_sha, dimensions, chunking)
            settings = engine.send("GET", f"/{args.reuse_index}/_settings")[args.reuse_index]["settings"]["index"]
            if settings.get("blocks", {}).get("write") != "true":
                raise ValueError("增量复用要求已冻结的物理索引")
        embedding = Embedder(args.jar, profile_sha, dimensions)
        try:
            reused = install(engine, index, records, profile_sha, dimensions, chunking, args.reuse_index, identify_current, embedding)
        finally:
            embedding.stop()
    identify_current()
    if args.activate:
        activate(engine, alias, index, previous)
    print(json.dumps({"alias": alias, "index": index, "sequence": args.sequence, "policyEpoch": epoch,
                      "profileSha256": profile_sha, "dimensions": dimensions, "chunks": len(records),
                      "reused": reused, "activated": args.activate, "previousIndices": sorted(previous)}))


if __name__ == "__main__":
    main()
