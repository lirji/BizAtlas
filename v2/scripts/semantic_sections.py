"""从发行登记数据逐条还原已冻结知识的可审阅字段。"""

from hashlib import sha256
import json
from pathlib import Path
import re


STRATEGY = "title-section-480-v2"
WIDTH = 480
MAX_MANIFEST_BYTES = 40 * 1024 * 1024
SHA256 = re.compile(r"[a-f0-9]{64}")
BODY_FIELD = re.compile(r"[a-z][a-zA-Z0-9]{0,39}")
PARAGRAPH_BREAK = re.compile(r"\r?\n[^\S\r\n]*\r?\n")


def exact_cards(root, sequence, documents, native_manifests=()):
    """只采用当前权威摘要匹配的同 ID、同版本卡，草稿与新发行目录不参与。"""
    root = root.resolve()
    plans = json.loads((root / "releases.json").read_bytes())[:sequence]
    registered = len(plans)
    expected = {(row["knowledgeId"], row["version"]): row["inputSha256"] for row in documents.values()}
    if (not plans or [plan["sequence"] for plan in plans] != list(range(1, registered + 1))
            or registered + len(native_manifests) != sequence):
        raise ValueError("结构化语义索引需要连续登记至目标发行")
    batches = dict.fromkeys(batch for plan in plans for batch in plan["batches"])
    source_ref = Path(plans[-1]["sources"])
    sources = json.loads(registered_file(root, source_ref).read_bytes())
    native_cards = []
    for release, source in enumerate(native_manifests, registered + 1):
        manifest, manifest_sha = frozen_manifest(source, release)
        sources.update(manifest["sources"])
        for position, row in enumerate(manifest["cards"]):
            card = row["card"]
            if row["ref"] != f'{card["id"]}@{card["version"]}' or row["body"] != card["body"]:
                raise ValueError("原生发行中的卡片、精确引用和正文不一致")
            native_cards.append((card, f"native:{release}:{manifest_sha}#/cards/{position}/card"))
    result = {}

    def accept(card, locator):
        ref = (card["id"], card["version"])
        if ref not in expected or sha256(wire(card).encode()).hexdigest() != expected[ref]:
            return
        # 来源许可只用于本地人工复核，不能由发布态或公开访问自动推导模型处理许可。
        source_ids = sorted({item["source"] for claim in card["claims"] for item in claim.get("evidence", [])})
        review_sources = [{"id": key, "reuse": sources.get(key, {}).get("reuse", "UNKNOWN")} for key in source_ids]
        result.setdefault(ref, (card, locator, review_sources))

    for batch in batches:
        source = Path(batch) / "batch.json"
        cards = json.loads(registered_file(root, source).read_bytes())["cards"]
        for card in cards:
            accept(card, source.as_posix())
    for card, source in native_cards:
        accept(card, source)
    if result.keys() != expected.keys():
        raise ValueError("结构化来源与权威精确卡或输入摘要未完整对账")
    return result


def frozen_manifest(source, release):
    """按已发行回执摘要读取原生批次冻结字节。它不构成外发授权。"""
    checksum, separator, filename = source.partition("=")
    if not separator or not SHA256.fullmatch(checksum) or not filename:
        raise ValueError("原生发行清单需要登记为 SHA256=PATH")
    with Path(filename).open("rb") as stream:
        raw = stream.read(MAX_MANIFEST_BYTES + 1)
    if len(raw) > MAX_MANIFEST_BYTES or sha256(raw).hexdigest() != checksum:
        raise ValueError("原生发行清单摘要与冻结回执不一致")
    manifest = json.loads(raw)
    if (not isinstance(manifest, dict) or manifest.get("schemaVersion") != 1 or manifest.get("candidateRelease") != release
            or manifest.get("baseRelease") != release - 1 or not isinstance(manifest.get("cards"), list)
            or not isinstance(manifest.get("sources"), dict)):
        raise ValueError("原生发行清单不属于连续冻结发行")
    return manifest, checksum


def registered_file(root, relative):
    path = (root / relative).resolve()
    if not path.is_relative_to(root) or "drafts" in path.relative_to(root).parts:
        raise ValueError("发行登记不得引用草稿或知识目录之外的文件")
    return path


def wire(value):
    return json.dumps(value, ensure_ascii=False, separators=(",", ":"))


def paragraphs(value):
    start = 0
    for boundary in PARAGRAPH_BREAK.finditer(value):
        yield start, boundary.start()
        start = boundary.end()
    yield start, len(value)


def sections(card):
    """按知识类型的正文结构分段，标题提供上下文，原文字段与偏移可供逐片复核。"""
    title = card["title"].strip()
    if not title:
        raise ValueError("结构化分片需要精确卡标题")
    fields = [("/summary", card["summary"]), ("/scope", card["scope"])]
    if card.get("applicability"):
        fields.append(("/applicability", wire(card["applicability"])))
    for name, value in card["body"].items():
        if not BODY_FIELD.fullmatch(name) or not isinstance(value, str):
            raise ValueError("正文结构未登记安全的字段分片格式")
        fields.append(("/body/" + name, value))
    for path, value in fields:
        for left_boundary, right_boundary in paragraphs(value):
            for start in range(left_boundary, right_boundary, WIDTH):
                part = value[start:min(start + WIDTH, right_boundary)]
                text = part.strip()
                if text:
                    left = start + len(part) - len(part.lstrip())
                    yield title + "\n" + text, {
                        "chunkPath": path, "startOffset": left, "endOffset": left + len(text),
                        "knowledgeType": card["type"],
                    }
