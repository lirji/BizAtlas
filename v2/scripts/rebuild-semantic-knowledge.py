"""装载精确发行的独立语义索引。只生成本地批准文件明确列出的段落。"""

import argparse
from collections import Counter
from contextlib import nullcontext
from datetime import datetime, timezone
import fcntl
from hashlib import sha256
from importlib import import_module
import json
import math
import os
from pathlib import Path
import re
from secrets import token_hex
import stat
import subprocess
import sys
from time import monotonic, sleep
from urllib.parse import urlsplit

from reference_elasticsearch import Elasticsearch
import semantic_sections

rebuild = import_module("rebuild-reference-cards")
MAX_APPROVAL_BYTES = 4 * 1024 * 1024
MAX_CHUNKS = 12
CHUNKING = "title-body-480-v1"
CHUNK_WIDTHS = {CHUNKING: 480, "title-body-256-v1": 256}
CHUNKINGS = set(CHUNK_WIDTHS) | {semantic_sections.STRATEGY}
PROFILE = re.compile(r"[a-f0-9]{64}")
NAMESPACE = re.compile(r"[a-z0-9][a-z0-9-]{0,23}")
GRANT_ID = re.compile(r"[a-z0-9][a-z0-9-]{0,63}")
INDEX_PREFIX = "bizatlas-v2-semantic-"
RECEIPT_FIELDS = ("workspace", "sequence", "policyEpoch", "profileSha256", "knowledgeId", "version",
                  "inputSha256", "textSha256", "ordinal")
SECTION_FIELDS = {"chunkPath": "keyword", "startOffset": "integer", "endOffset": "integer", "knowledgeType": "keyword"}
SOURCE_FIELDS = {"workspace", "sequence", "policyEpoch", "knowledgeId", "version", "inputSha256",
                 "title", "indexedText", "truncated"}
MAX_EMBEDDING_BYTES = 8192
MAX_ATTEMPTS = 2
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
            or chunking not in CHUNKINGS or not 1 <= dims <= maxima.get(model, 0) or not re.fullmatch("[a-z0-9][a-z0-9.-]{0,63}", revision)):
        raise ValueError("语义索引配置未声明有效区域、模型、配置版本和向量维数")
    return digest("|".join(("openai", origin, model, revision, str(dims), chunking))), dims, region


def legacy_chunks(doc, chunking):
    width = CHUNK_WIDTHS[chunking]
    title = doc["title"].strip()
    body = doc["indexedText"].strip()
    for ordinal in range(min(MAX_CHUNKS, (max(1, len(body)) + width - 1) // width)):
        offset = ordinal * width
        text = "\n".join(filter(None, (title, body[offset:offset + width].strip())))
        yield text, {}


def iter_chunks(documents, locators, chunking, cards=None):
    """审阅、库存和装载复用同一个出站载荷生成器，避免授权按相似文本意外扩张。"""
    pending = None if locators is None else set(locators)
    for doc in documents.values():
        if chunking == semantic_sections.STRATEGY:
            card = cards[(doc["knowledgeId"], doc["version"])][0]
            source = semantic_sections.sections(card)
        else:
            source = legacy_chunks(doc, chunking)
        for ordinal, (text, location) in enumerate(source):
            locator = f'{doc["knowledgeId"]}@{doc["version"]}#{ordinal}'
            if pending is not None:
                if locator not in pending:
                    continue
                pending.remove(locator)
            yield locator, ordinal, text, doc, location
    if pending:
        raise ValueError("选择的段落未完整匹配当前精确发行")


def chunks(documents, approval, profile_sha, chunking, cards=None):
    """同时使用 Authority 精确内容摘要和生成内容摘要，正文有变化时重算对应向量。"""
    result = {}
    for locator, ordinal, text, doc, location in iter_chunks(documents, approval, chunking, cards):
        text_sha = digest(text)
        if not 1 <= len(text.encode()) <= MAX_EMBEDDING_BYTES or approval[locator] != text_sha:
            raise ValueError("获准段落与当前权威投影摘要不一致")
        identity = digest("|".join((profile_sha, locator, doc["inputSha256"], text_sha)))
        data = {field: doc[field] for field in ("workspace", "sequence", "policyEpoch", "knowledgeId", "version", "inputSha256")}
        data.update(profileSha256=profile_sha, textSha256=text_sha, ordinal=ordinal)
        data.update(location)
        result[identity] = (locator, text, data)
    if not result:
        raise ValueError("未批准任何语义段落")
    return result


def write_review(path, documents, locators, review, verify_current, cards=None):
    """私有审阅文件只包含明确选定的精确分片，不能直接作为调用授权。"""
    entries = []
    for locator, _, text, doc, location in iter_chunks(documents, locators, review["chunking"], cards):
        if not text:
            raise ValueError("审阅段落不能为空")
        entries.append({"locator": locator, "textSha256": digest(text), "inputSha256": doc["inputSha256"],
                        "text": text, **location})
    if not entries or verify_current():
        raise ValueError("权威装载范围在审阅期间发生变化，或未选定段落")
    write_private_json(path, {**review, "chunks": entries})


def write_private_json(path, value):
    content = json.dumps(value, ensure_ascii=False, indent=2) + "\n"
    with os.fdopen(os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), "w", encoding="utf-8") as stream:
        stream.write(content)


def verified_snapshot(path, expected, sequence, content_sha):
    """既有冻结全文回执只用于离线清点，在线装载仍需实时权威身份。"""
    with path.open("rb") as stream:
        raw = stream.read(rebuild.MAX_RELEASE_BYTES + 1)
    if len(raw) > rebuild.MAX_RELEASE_BYTES:
        raise ValueError("冻结全文超过发行读取预算")
    documents = json.loads(raw)
    if not isinstance(documents, dict) or len(documents) != expected:
        raise ValueError("冻结全文条数与发行登记不一致")
    epochs, refs = set(), set()
    for key, doc in documents.items():
        if (not isinstance(doc, dict) or doc.keys() != SOURCE_FIELDS or doc["sequence"] != sequence
                or doc["workspace"] != "reference" or type(doc["policyEpoch"]) is not int or doc["policyEpoch"] < 1
                or type(doc["version"]) is not int or not 1 <= doc["version"] <= 0xFFFF_FFFF
                or not rebuild.CARD_ID.fullmatch(doc["knowledgeId"]) or doc["knowledgeId"] in refs
                or key != f'{sequence}~{doc["knowledgeId"]}~{doc["version"]}'
                or not PROFILE.fullmatch(doc["inputSha256"]) or not isinstance(doc["title"], str)
                or not isinstance(doc["indexedText"], str) or type(doc["truncated"]) is not bool):
            raise ValueError("冻结全文出现跨发行、重复或无效输入")
        epochs.add(doc["policyEpoch"])
        refs.add(doc["knowledgeId"])
    if len(epochs) != 1 or canonical_snapshot_digest(documents) != content_sha:
        raise ValueError("冻结全文摘要或策略修订与原回执不符")
    return epochs.pop(), documents


def canonical_snapshot_digest(documents):
    receipt = sha256()
    for doc in sorted(documents.values(), key=lambda value: value["knowledgeId"]):
        receipt.update(json.dumps(doc, sort_keys=True, ensure_ascii=False, separators=(",", ":")).encode() + b"\n")
    return receipt.hexdigest()


def inventory(documents, context, rate, cards):
    """输出可签收的精确字段定位、所需额度以及第三方来源核对线索，无正文与凭据。"""
    entries, references = [], {}
    states, types = Counter(), Counter()
    input_bound, largest = 0, 0
    for locator, _, text, doc, location in iter_chunks(documents, None, context["chunking"], cards):
        reference = f'{doc["knowledgeId"]}@{doc["version"]}'
        if reference not in references:
            ref = (doc["knowledgeId"], doc["version"])
            entry = {"inputSha256": doc["inputSha256"]}
            if cards is not None:
                entry.update(cardFile=cards[ref][1], sources=cards[ref][2])
            references[reference] = entry
        size = len(text.encode())
        vectorizable = 1 <= size <= MAX_EMBEDDING_BYTES
        status = "pending" if vectorizable else "excluded"
        states[status] += 1
        types[location.get("knowledgeType", doc["knowledgeId"].split(".", 1)[0])] += 1
        entries.append({"locator": locator, "inputSha256": doc["inputSha256"], "textSha256": digest(text),
                        "status": status, "inputTokenUpperBound": size, **location})
        if vectorizable:
            input_bound += size
            largest = max(size, largest)
    for row in entries:
        row["fieldPermission"] = "pending"
    pending_cards = len({entry["locator"].rsplit("#", 1)[0] for entry in entries if entry["status"] == "pending"})
    return {**context, "inputSourceSha256": canonical_snapshot_digest(documents),
            "counts": {"cards": len(documents), "candidateCards": pending_cards, "candidateChunks": len(entries),
                       "approvedCards": 0, "approvedChunks": 0, "pendingCards": pending_cards,
                       "pendingChunks": states["pending"], "excludedCards": len(documents) - pending_cards,
                       "excludedChunks": states["excluded"],
                       "cardsWithSourceRestrictions": sum(bool(row.get("sources")) for row in references.values()),
                       "succeededCards": 0, "succeededChunks": 0, "failedChunks": 0},
            "byType": dict(sorted(types.items())),
            "documentEstimate": {"inputTokenUpperBound": input_bound, "maxInputTokenUpperBound": largest,
                                 "requestUpperBound": states["pending"], "nanoUsdPerInputToken": rate,
                                 "nanoUsdUpperBound": None if rate is None else input_bound * rate},
            "references": references, "chunks": entries}


def mapping(profile_sha, dimensions, chunking, build_sha=None):
    indexes = {field: {"type": "keyword"} for field in RECEIPT_FIELDS}
    for key, value in {"sequence": "long", "policyEpoch": "long", "version": "long", "ordinal": "integer"}.items():
        indexes[key] = {"type": value}
    if chunking == semantic_sections.STRATEGY:
        indexes.update({field: {"type": kind} for field, kind in SECTION_FIELDS.items()})
    indexes["vector"] = {"type": "dense_vector", "dims": dimensions, "index": True, "similarity": "cosine",
                         "index_options": {"type": "hnsw"}}
    meta = {"profileSha256": profile_sha, "chunking": chunking}
    if build_sha is not None:
        meta["buildSha256"] = build_sha
    return {"settings": {"number_of_shards": 1, "number_of_replicas": 0, "index.mapping.exclude_source_vectors": False},
            "mappings": {"dynamic": "strict", "_meta": meta, "properties": indexes}}


def ensure_mapping(engine, index, profile_sha, dimensions, chunking, build_sha=None):
    current = engine.send("GET", f"/{index}/_mapping")[index]["mappings"]
    expected = mapping(profile_sha, dimensions, chunking, build_sha)["mappings"]
    vector = current.get("properties", {}).get("vector", {})
    if (not expected["_meta"].items() <= current.get("_meta", {}).items() or vector.get("type") != "dense_vector"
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


class BuildJournal:
    """保留派发尝试及文件锁，未确认的请求需人工对账后显式补发，最多补发一次。"""

    def __init__(self, directory, index, build_sha, grant_id, ledger_binding, reservations, resume, retry):
        self.directory = directory
        self.path = directory / (index + ".jsonl")
        self.header = {"index": index, "buildSha256": build_sha, "grantId": grant_id, "ledgerBinding": ledger_binding}
        self.reservation_floor = reservations
        self.resume = resume
        self.retry = retry
        self.attempts = Counter()
        self.usages = {}
        self.stream = None
        self.pending = None

    def __enter__(self):
        if self.directory.is_symlink() or stat.S_IMODE(self.directory.stat().st_mode) & 0o077:
            raise ValueError("向量续传账册必须置于私有目录")
        flags = os.O_RDWR | os.O_NOFOLLOW | os.O_NONBLOCK
        if not self.resume:
            flags |= os.O_CREAT | os.O_EXCL
        with os.fdopen(os.open(self.path, flags, 0o600), "r+", encoding="utf-8") as stream:
            info = os.fstat(stream.fileno())
            if not stat.S_ISREG(info.st_mode) or stat.S_IMODE(info.st_mode) & 0o077 or info.st_size > MAX_APPROVAL_BYTES:
                raise ValueError("向量续传账册不是受限的私有记录")
            fcntl.flock(stream.fileno(), fcntl.LOCK_EX | fcntl.LOCK_NB)
            self.stream = stream
            if self.resume:
                prior_header = json.loads(stream.readline())
                baseline = prior_header.pop("initialReservations", None)
                if prior_header != self.header or type(baseline) is not int or baseline < 0:
                    raise ValueError("续传账册与原精确索引、外发批准编号或费用账本不匹配")
                current_reservations = self.reservation_floor
                self.reservation_floor = baseline
                for line in stream:
                    row = json.loads(line)
                    locator = row["locator"]
                    attempt = row["attempt"]
                    if "inputTokens" in row:
                        self.record_usage(locator, attempt, row["inputTokens"], persist=False)
                    elif type(attempt) is int and attempt == self.attempts[locator] + 1 and attempt <= MAX_ATTEMPTS:
                        self.attempts[locator] = attempt
                    else:
                        raise ValueError("续传账册存在无效派发记录")
                if current_reservations < self.minimum_reservations():
                    raise ValueError("原费用账本预占记录已减少，须人工对账")
            else:
                self.append({**self.header, "initialReservations": self.reservation_floor})
                directory_fd = os.open(self.directory, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW)
                try:
                    os.fsync(directory_fd)
                finally:
                    os.close(directory_fd)
            # 持有描述符和锁直到整次索引操作结束。
            self.stream = os.fdopen(os.dup(stream.fileno()), "a", encoding="utf-8")
        return self

    def __exit__(self, *_):
        self.stream.close()

    def append(self, row):
        self.stream.write(json.dumps(row, separators=(",", ":")) + "\n")
        self.stream.flush()
        os.fsync(self.stream.fileno())

    def before_dispatch(self, locator):
        self.pending = locator
        tried = self.attempts[locator]
        if tried and (not self.retry or tried >= MAX_ATTEMPTS):
            raise ValueError("缺少该分片的写入确认，需先对账并核对有限补发额度")
        self.append({"locator": locator, "attempt": tried + 1})
        self.attempts[locator] = tried + 1

    def record_usage(self, locator, attempt, tokens, *, persist=True):
        key = (locator, attempt)
        if (attempt != self.attempts[locator] or not 1 <= attempt <= MAX_ATTEMPTS
                or key in self.usages or type(tokens) is not int or not 1 <= tokens <= MAX_EMBEDDING_BYTES):
            raise ValueError("续传账册存在无效的供应商用量回执")
        if persist:
            self.append({"locator": locator, "attempt": attempt, "inputTokens": tokens})
        self.usages[key] = tokens

    def summary(self):
        attempts = self.attempts.total()
        receipts = len(self.usages)
        return {"dispatchAttempts": attempts, "usageReceipts": receipts, "inputTokens": sum(self.usages.values()),
                "unconfirmedAttempts": attempts - receipts}

    def minimum_reservations(self):
        # 未确认的尝试可能已发出且产生费用。无对应预占时须先对账，不能推定未派发。
        return self.reservation_floor + self.attempts.total()


class Embedder:
    """以受控子进程共用 Java 的付费调用控制，出错时保留原别名。"""

    def __init__(self, jar, profile_sha, dimensions, requests_per_minute, verify_dispatch, approval_sha):
        self.jar = jar
        self.profile_sha = profile_sha
        self.dimensions = dimensions
        self.spacing = 60 / requests_per_minute
        self.verify_dispatch = verify_dispatch
        self.approval_sha = approval_sha
        self.next_dispatch = 0
        self.process = None
        self.journal = None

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
        wait = self.next_dispatch - monotonic()
        if wait > 0:
            sleep(wait)
        if os.environ.get(ENV + "BUILD_ENABLED") != "true":
            raise ValueError("未启用向量构建，无法补齐缺失向量")
        if self.process is None:
            self.process = subprocess.Popen(["java", "-jar", str(self.jar), "embed-search-documents"],
                                            stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True, encoding="utf-8")
        # 限流或子进程启动期间可能失权，冻结发行的逐条回读须尽量贴近实际派发。
        minimum_reservations = self.verify_dispatch(locator)
        if self.journal:
            self.journal.before_dispatch(locator)
        self.next_dispatch = monotonic() + self.spacing
        self.process.stdin.write(json.dumps({"sequence": sequence, "locator": locator, "text": text,
                                             "approvalSha256": self.approval_sha,
                                             "minimumReservations": minimum_reservations}, ensure_ascii=False) + "\n")
        self.process.stdin.flush()
        reply = json.loads(self.process.stdout.readline(192 * 1024))
        tokens = reply.get("inputTokens")
        if (reply.get("profileSha256") != self.profile_sha or type(tokens) is not int
                or not 1 <= tokens <= len(text.encode())):
            raise ValueError("生成向量的配置摘要与索引不符")
        vector = check_vector(reply.get("vector"), self.dimensions)
        if self.journal:
            self.journal.record_usage(locator, self.journal.attempts[locator], tokens)
        return vector


def has_write_block(engine, index):
    settings = engine.send("GET", f"/{index}/_settings")[index]["settings"]["index"]
    return settings.get("blocks", {}).get("write") == "true"


def store_vector(engine, index, key, metadata, vector):
    payload = "".join(json.dumps(operation, ensure_ascii=False, allow_nan=False) + "\n" for operation in (
        {"create": {"_id": key}}, {**metadata, "vector": vector}
    )).encode()
    receipt = engine.send("POST", f"/{index}/_bulk", payload, ndjson=True)
    items = receipt["items"]
    if receipt.get("errors") or len(items) != 1 or items[0].get("create", {}).get("_id") != key:
        raise ValueError("语义索引分片写入未得到精确确认")


def install(engine, index, records, profile_sha, dimensions, chunking, reuse, identify_current, embed,
            *, resume=False, build_sha=None, journal=None, stats=None):
    if stats is None:
        stats = Counter()
    expected_mapping = mapping(profile_sha, dimensions, chunking, build_sha)
    if not resume or not engine.send("GET", f"/{index}/_mapping", missing=True):
        # 日志已建立但还未成功创建物理索引时可恢复，存在派发记录则须先核对原索引。
        if journal and journal.attempts:
            raise ValueError("续传索引缺失且账册已有派发记录")
        engine.send("PUT", f"/{index}", expected_mapping)
    else:
        ensure_mapping(engine, index, profile_sha, dimensions, chunking, build_sha)
        if has_write_block(engine, index):
            verify_index(engine, index, records, profile_sha, dimensions, chunking, build_sha)
            stats["resumed"] = len(records)
            return 0
    reused = 0
    identifiers = list(records)
    for start in range(0, len(identifiers), rebuild.PAGE_SIZE):
        identify_current()
        keys = identifiers[start:start + rebuild.PAGE_SIZE]
        installed = old_vectors(engine, reuse, keys)
        saved = old_vectors(engine, index, keys) if resume else {}
        for key in keys:
            locator, text, metadata = records[key]
            if key in saved:
                if any(saved[key].get(field) != value for field, value in metadata.items()):
                    raise ValueError("续传索引已保存段落与预期输入不一致")
                check_vector(saved[key].get("vector"), dimensions)
                stats["resumed"] += 1
                continue
            prior = installed.get(key, {})
            stable_fields = metadata.keys() - {"sequence", "policyEpoch"}
            if prior and all(prior.get(field) == metadata[field] for field in stable_fields):
                vector = check_vector(prior.get("vector"), dimensions)
                store_vector(engine, index, key, metadata, vector)
                reused += 1
                stats["reused"] += 1
            else:
                if journal:
                    journal.pending = locator
                vector = embed(metadata["sequence"], locator, text)
                # 每个付费回执立即持久化，避免中断时重发前面已成功的分片。
                store_vector(engine, index, key, metadata, vector)
                stats["generated"] += 1
                if journal:
                    journal.pending = None
    engine.send("POST", f"/{index}/_refresh")
    if engine.send("GET", f"/{index}/_count")["count"] != len(records):
        raise ValueError("索引条数不符，暂不冻结")
    engine.send("PUT", f"/{index}/_block/write")
    engine.send("POST", f"/{index}/_refresh")
    verify_index(engine, index, records, profile_sha, dimensions, chunking, build_sha)
    return reused


def verify_index(engine, index, records, profile_sha, dimensions, chunking, build_sha=None):
    ensure_mapping(engine, index, profile_sha, dimensions, chunking, build_sha)
    if not has_write_block(engine, index):
        raise ValueError("只读校验前必须冻结向量物理索引")
    if engine.send("GET", f"/{index}/_count")["count"] != len(records):
        raise ValueError("语义索引记录数与批准段落不符")
    identities = list(records)
    for start in range(0, len(identities), rebuild.PAGE_SIZE):
        keys = identities[start:start + rebuild.PAGE_SIZE]
        installed = old_vectors(engine, index, keys)
        for key in keys:
            source = installed.get(key, {})
            if any(source.get(field) != value for field, value in records[key][2].items()):
                raise ValueError("语义索引回读发行、策略、引用和内容摘要不符")
            check_vector(source.get("vector"), dimensions)


def activate(engine, alias, index, previous):
    actions = [{"remove": {"index": old, "alias": alias, "must_exist": True}} for old in previous]
    actions.append({"add": {"index": index, "alias": alias, "is_write_index": True}})
    response = engine.send("POST", "/_aliases", {"actions": actions})
    if not response.get("acknowledged") or response.get("errors") or set(engine.send("GET", f"/_alias/{alias}")) != {index}:
        raise ValueError("未确认语义索引别名切换")


def ledger_binding(directory, grant_id, *, create=False):
    """将续传账册与实际费用文件绑定，避免换空账本后从头占用原授权额度。"""
    if not directory or not GRANT_ID.fullmatch(grant_id):
        raise ValueError("续传需提供合法的批准编号及费用账本目录")
    flags = os.O_NOFOLLOW | os.O_NONBLOCK | (os.O_RDWR | os.O_CREAT if create else os.O_RDONLY)
    directory_fd = os.open(directory, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW)
    try:
        descriptor = os.open(grant_id + ".ledger", flags, 0o600, dir_fd=directory_fd)
        try:
            info = os.fstat(descriptor)
            if not stat.S_ISREG(info.st_mode) or info.st_size % 16:
                raise ValueError("费用账本缺损或不是普通文件")
            if create:
                # 即使还未派发，续传已记录绑定的账号目录项也需稳定落盘。
                os.fsync(directory_fd)
            return digest(f"{info.st_dev}:{info.st_ino}"), info.st_size // 16
        finally:
            os.close(descriptor)
    finally:
        os.close(directory_fd)


def run_candidate(args, engine, alias, records, profile_sha, dimensions, chunking,
                  identify_current, identify_dispatch, minute_rate, grant_id, approval_sha):
    previous = engine.send("GET", f"/_alias/{alias}", missing=True)
    index = args.restore_index or args.resume_index or f"{alias}-{token_hex(6)}"
    lines = [json.dumps(meta, sort_keys=True, separators=(",", ":")) for _, _, meta in records.values()]
    build_sha = digest("\n".join(sorted(lines)))
    stats = Counter()
    receipt = {"alias": alias, "index": index, "sequence": args.sequence, "requestsPerMinute": minute_rate,
               "policyEpoch": next(iter(records.values()))[2]["policyEpoch"],
               "profileSha256": profile_sha, "dimensions": dimensions, "chunks": len(records),
               "buildSha256": build_sha, "activated": False, "previousIndices": sorted(previous)}
    if args.restore_index:
        verify_index(engine, index, records, profile_sha, dimensions, chunking)
        stats["reused"] = len(records)
    else:
        if args.reuse_index:
            ensure_mapping(engine, args.reuse_index, profile_sha, dimensions, chunking)
            if not has_write_block(engine, args.reuse_index):
                raise ValueError("增量复用要求已冻结的物理索引")
        ledger_dir = os.environ.get(ENV + "LEDGER")
        binding, reservations = (ledger_binding(ledger_dir, grant_id, create=not args.resume_index)
                                 if args.journal_dir else (None, 0))
        progress = (BuildJournal(args.journal_dir, index, build_sha, grant_id, binding, reservations,
                                 bool(args.resume_index), args.retry_failed) if args.journal_dir else nullcontext())
        by_locator = {locator: metadata for locator, _, metadata in records.values()}
        print(json.dumps({**receipt, "state": "building"}), file=sys.stderr, flush=True)
        with progress as journal:
            def verify_dispatch(locator):
                minimum_reservations = 0
                if journal:
                    minimum_reservations = journal.minimum_reservations()
                    current_binding, reservations = ledger_binding(ledger_dir, grant_id)
                    if current_binding != binding or reservations < minimum_reservations:
                        raise ValueError("续传期间原费用账本已替换或缺少已核用量，须人工对账")
                identify_dispatch(by_locator[locator])
                return minimum_reservations

            embedding = Embedder(args.jar, profile_sha, dimensions, minute_rate, verify_dispatch, approval_sha)
            embedding.journal = journal
            try:
                install(engine, index, records, profile_sha, dimensions, chunking, args.reuse_index,
                        identify_current, embedding, resume=bool(args.resume_index), build_sha=build_sha,
                        journal=journal, stats=stats)
            except (ValueError, RuntimeError, OSError, KeyboardInterrupt):
                paused = journal.pending if journal else None
                usage = journal.summary() if journal else {}
                print(json.dumps({**receipt, "state": "paused", "failedLocator": paused,
                                  "remaining": len(records) - sum(stats.values()), **stats, **usage}),
                      file=sys.stderr, flush=True)
                raise
            finally:
                embedding.stop()
            if journal:
                receipt.update(journal.summary())
    identify_current()
    if args.activate:
        activate(engine, alias, index, previous)
        receipt["activated"] = True
    print(json.dumps({**receipt, "state": "verified", "reused": 0, **stats}))


def renew_isolated_identity(project, env_file, fixture_path, authority):
    """复用已登记隔离账号持续续签，避免大批量运行跨过单个短期令牌有效期。"""
    governance = import_module("verify-rehearsal-governance")
    config = governance.load_config(fixture_path)
    topology = governance.Topology(project, env_file)
    topology.check_port("authority", 18814, authority)
    topology.check_port("keycloak", 8080, config["issuer"].removesuffix("/realms/" + governance.REALM))
    token, refresh_at = None, 0

    def renew():
        nonlocal token, refresh_at
        if monotonic() >= refresh_at:
            token = governance.login(config, "projection")
            refresh_at = monotonic() + 240  # 现有隔离 realm 的访问令牌有效期为 300 秒。
        return token

    return renew


def exact_dispatch_check(authority, documents, epoch):
    """沿相同最小权限的全文重建接口复核当前待派发的精确卡片。"""
    predecessors = {}
    after = None
    for knowledge_id in sorted(doc["knowledgeId"] for doc in documents.values()):
        predecessors[knowledge_id] = after
        after = knowledge_id

    def check(metadata):
        key = metadata["knowledgeId"]
        revision, rows, _ = authority.page(predecessors[key], epoch)
        if (metadata["sequence"] != authority.sequence or revision != epoch or not rows
                or any(rows[0].get(field) != metadata[field] for field in ("knowledgeId", "version", "inputSha256"))):
            raise ValueError("待派发段落的精确卡片、当前许可或策略修订已变化")

    return check


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    if sys.version_info < (3, 11):
        parser.error("语义索引重建需要 Python 3.11 或更新版本")
    parser.add_argument("--origin")
    source = parser.add_mutually_exclusive_group(required=True)
    source.add_argument("--authority")
    source.add_argument("--snapshot", type=Path, help="仅离线清点，使用已核定的冻结全文快照")
    parser.add_argument("--snapshot-sha256", help="对应的权威全文规范摘要")
    parser.add_argument("--compose-project", help="隔离 Authority 续签用的 Compose 项目名")
    parser.add_argument("--env-file", type=Path, help="隔离 Authority 续签用的 Compose 环境文件")
    parser.add_argument("--fixture-config", type=Path, help="隔离 Keycloak 投影身份配置")
    parser.add_argument("--namespace", required=True)
    parser.add_argument("--sequence", required=True, type=int)
    parser.add_argument("--expected", required=True, type=int)
    parser.add_argument("--jar", type=Path)
    parser.add_argument("--review-locator", action="append", metavar="ID@VERSION#ORDINAL",
                        help="只从权威投影提取指定段落供本地审阅，可重复指定")
    parser.add_argument("--review-output", type=Path, help="写入私有的新 JSON 审阅文件")
    parser.add_argument("--inventory-output", type=Path, help="只生成私有的分片审批清单与本地额度估算")
    parser.add_argument("--nano-usd-per-input-token", type=int,
                        help="可选。离线估算用已核费率，单位为每输入 Token 的纳美元数")
    parser.add_argument("--knowledge-data", type=Path,
                        help="结构化策略使用的精确发行知识目录，将每张卡与权威输入摘要逐条对账")
    parser.add_argument("--native-manifest", action="append", default=[], metavar="SHA256=PATH",
                        help="按发行顺序附加权威回执已冻结的原生批次，可重复指定")
    parser.add_argument("--reuse-index", help="复用同配置已冻结索引中的相同段落")
    parser.add_argument("--resume-index", help="继续完成同发行、同策略和同批准分片的候选物理索引")
    parser.add_argument("--journal-dir", type=Path, help="已建立的私有目录，存储续传和有限补发账册")
    parser.add_argument("--retry-failed", action="store_true", help="费用和回执完成对账后允许单片有限补发")
    parser.add_argument("--restore-index", help="回切同发行、当前策略及同配置下对账一致的物理索引")
    parser.add_argument("--activate", action="store_true", help="安装后切换当前配置的精确发行读别名")
    args = parser.parse_args()
    if (not NAMESPACE.fullmatch(args.namespace) or not 1 <= args.sequence <= 0xFFFF_FFFF
            or not 1 <= args.expected <= 50_000
            or args.restore_index and (args.reuse_index or args.resume_index or not args.activate)):
        parser.error("需要独立命名空间、精确发行和有界装载范围")
    offline = args.inventory_output or args.review_locator
    if offline:
        if any((args.origin, args.jar, args.reuse_index, args.resume_index, args.restore_index, args.activate,
                args.journal_dir, args.retry_failed)):
            parser.error("清点或审阅只读取冻结发行，不执行索引操作")
        if args.inventory_output:
            if (args.review_locator or args.review_output or args.nano_usd_per_input_token is not None
                    and not 1 <= args.nano_usd_per_input_token <= 1_000_000):
                parser.error("分片清单需要一个新文件；若提供费率，须在有效范围内")
        elif (not args.review_output or len(args.review_locator) > 32
                or len(set(args.review_locator)) != len(args.review_locator) or args.nano_usd_per_input_token):
            parser.error("正文审阅只接受最多 32 个互异的段落及一个新文件")
    elif args.review_output or not args.origin or not args.jar or args.nano_usd_per_input_token is not None:
        parser.error("构建语义索引需要 --origin 和 --jar，审阅必须指定段落")
    if (args.snapshot and (not offline or not PROFILE.fullmatch(args.snapshot_sha256 or ""))
            or args.snapshot_sha256 and not args.snapshot):
        parser.error("冻结文件仅可在离线清点或正文审阅使用，并须提供同发行规范摘要")
    identity = (args.compose_project, args.env_file, args.fixture_config)
    if any(identity) and (not all(identity) or not args.authority):
        parser.error("隔离短期身份续签需要同项目的 Authority、环境文件及身份配置")
    if args.resume_index and not args.journal_dir or args.retry_failed and not args.resume_index:
        parser.error("续传需提供原私有账册，不自动补发未确认请求")
    profile_sha, dimensions, region = profile(os.environ)
    chunking = os.environ.get(ENV + "CHUNKING", CHUNKING)
    structured = chunking == semantic_sections.STRATEGY
    if args.native_manifest and not structured:
        parser.error("原生批次清单仅用于结构化分片")
    if structured != bool(args.knowledge_data) or structured and not offline and not args.restore_index and not args.journal_dir:
        parser.error("结构化分片须提供精确发行知识目录，构建须同时指定私有账册目录")
    alias = f"{INDEX_PREFIX}{args.namespace}-r{args.sequence}-{profile_sha[:16]}"
    physical_pattern = rf"{re.escape(INDEX_PREFIX + args.namespace)}-r[1-9][0-9]{{0,9}}-{profile_sha[:16]}-[a-f0-9]{{12}}"
    restore_pattern = re.escape(alias) + r"-[a-f0-9]{12}"
    if (args.reuse_index and not re.fullmatch(physical_pattern, args.reuse_index)
            or any(value and not re.fullmatch(restore_pattern, value) for value in (args.resume_index, args.restore_index))
            or args.resume_index and args.resume_index == args.reuse_index):
        parser.error("复用或回切索引必须属于当前语义命名空间与模型配置")
    if args.snapshot:
        epoch, documents = verified_snapshot(args.snapshot, args.expected, args.sequence, args.snapshot_sha256)

        def has_more_documents():
            return False
    else:
        token = renew_isolated_identity(*identity, args.authority) if all(identity) else None
        authority = rebuild.Authority(args.authority, args.sequence, token) if token else rebuild.Authority(args.authority, args.sequence)
        epoch, last_key, documents = rebuild.source_documents(authority, args.expected)

        def has_more_documents():
            return bool(authority.page(last_key, epoch)[1])
    cards = semantic_sections.exact_cards(args.knowledge_data, args.sequence, documents, args.native_manifest) if structured else None
    review = {"sequence": args.sequence, "policyEpoch": epoch, "profileSha256": profile_sha,
              "dimensions": dimensions, "region": region, "chunking": chunking}
    if args.inventory_output:
        listing = inventory(documents, review, args.nano_usd_per_input_token, cards)
        if has_more_documents():
            raise ValueError("权威装载范围已发生变化")
        write_private_json(args.inventory_output, listing)
        return
    if args.review_locator:
        write_review(args.review_output, documents, args.review_locator, review, has_more_documents, cards)
        return
    approval_file = Path(os.environ[ENV + "APPROVAL"])
    credential = os.environ["BIZATLAS_V2_SEARCH_OPENAI_API_KEY"]
    if not re.fullmatch(r"[A-Za-z0-9._-]{8,512}", credential) or credential.startswith("fixture-") != (region == "fixture"):
        raise ValueError("语义索引额度授权需要与环境相符的供应商凭据")

    def approval_bytes():
        with approval_file.open("rb") as stream:
            raw = stream.read(MAX_APPROVAL_BYTES + 1)
        if len(raw) > MAX_APPROVAL_BYTES:
            raise ValueError("语义构建授权超出读取预算")
        return raw

    raw = approval_bytes()
    grant = json.loads(raw)
    approval_sha = sha256(raw).hexdigest()
    approved = grant["document"][str(args.sequence)]
    not_before, expires_at = datetime.fromisoformat(grant["notBefore"]), datetime.fromisoformat(grant["expiresAt"])
    if (grant["provider"] != "openai" or grant["region"] != region or grant["profileSha256"] != profile_sha
            or grant["credentialSha256"] != digest(credential) or not GRANT_ID.fullmatch(grant["grantId"])
            or not isinstance(approved, dict) or not all(PROFILE.fullmatch(value) for value in approved.values())):
        raise ValueError("向量构建授权与目标发行、供应商或模型配置不符")
    rate = grant["limits"]["requestsPerMinute"]
    if type(rate) is not int or not 1 <= rate <= 50_000:
        raise ValueError("向量装载需要有效的每分钟请求上限")

    def check_approval():
        now = datetime.now(timezone.utc)
        if not not_before <= now < expires_at or sha256(approval_bytes()).hexdigest() != approval_sha:
            raise ValueError("向量构建授权已变化或失效")

    check_approval()
    records = chunks(documents, approved, profile_sha, chunking, cards)
    check_document = exact_dispatch_check(authority, documents, epoch)

    def identify_current():
        if has_more_documents():
            raise ValueError("权威全文末尾、策略版本或装载范围发生变化")
        check_approval()

    def identify_dispatch(metadata):
        check_document(metadata)
        check_approval()

    engine = Elasticsearch(args.origin)
    run_candidate(args, engine, alias, records, profile_sha, dimensions, chunking, identify_current,
                  identify_dispatch, rate, grant["grantId"], approval_sha)


if __name__ == "__main__":
    main()
