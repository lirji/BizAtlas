"""从发行登记数据逐条还原已冻结知识的可审阅字段。"""

from hashlib import sha256
import json
from pathlib import Path
import re


STRATEGY = "title-section-480-v2"
WIDTH = 480
BODY_FIELD = re.compile(r"[a-z][a-zA-Z0-9]{0,39}")
PARAGRAPH_BREAK = re.compile(r"\r?\n[^\S\r\n]*\r?\n")


def exact_cards(root, sequence, documents):
    """只采用当前权威摘要匹配的同 ID、同版本卡，草稿与新发行目录不参与。"""
    root = root.resolve()
    plans = json.loads((root / "releases.json").read_bytes())
    expected = {(row["knowledgeId"], row["version"]): row["inputSha256"] for row in documents.values()}
    if [plan["sequence"] for plan in plans[:sequence]] != list(range(1, sequence + 1)):
        raise ValueError("结构化语义索引需要连续登记至目标发行")
    batches = dict.fromkeys(batch for plan in plans[:sequence] for batch in plan["batches"])
    source_ref = Path(plans[sequence - 1]["sources"])
    sources = json.loads(registered_file(root, source_ref).read_bytes())
    result = {}
    for batch in batches:
        source = Path(batch) / "batch.json"
        cards = json.loads(registered_file(root, source).read_bytes())["cards"]
        for card in cards:
            ref = (card["id"], card["version"])
            if ref not in expected or sha256(wire(card).encode()).hexdigest() != expected[ref]:
                continue
            # 来源许可只用于本地人工复核，不能由发布态或公开访问自动推导模型处理许可。
            source_ids = sorted({item["source"] for claim in card["claims"] for item in claim.get("evidence", [])})
            review_sources = [{"id": key, "reuse": sources.get(key, {}).get("reuse", "UNKNOWN")} for key in source_ids]
            result.setdefault(ref, (card, source.as_posix(), review_sources))
    if result.keys() != expected.keys():
        raise ValueError("结构化来源与权威精确卡或输入摘要未完整对账")
    return result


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
