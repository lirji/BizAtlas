"""离线复核 R83 的四项模型账本，可另存下一批片段的私有审阅候选。"""

import argparse
from collections import Counter, defaultdict, deque
from decimal import Decimal
from hashlib import sha256
import json
import os
from pathlib import Path
import stat
import struct
import sys


AUDIT_SHA256 = "98867a119d1746894b51b5b114492c3e217fed1f7335f7d68772d0af59f30e58"
MAX_EVIDENCE_BYTES = 16 * 1024 * 1024
NANO_USD = Decimal("0.000000001")
USD_REPORT_PRECISION = Decimal("0.00000001")


def private_bytes(path):
    fd = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
    with os.fdopen(fd, "rb") as stream:
        metadata = os.fstat(stream.fileno())
        if not stat.S_ISREG(metadata.st_mode) or stat.S_IMODE(metadata.st_mode) != 0o600:
            raise ValueError("审阅证据须为权限 0600 的私有普通文件")
        raw = stream.read(MAX_EVIDENCE_BYTES + 1)
    if len(raw) > MAX_EVIDENCE_BYTES:
        raise ValueError("私有证据超过本机读取上限")
    return raw


def private_json(path):
    return json.loads(private_bytes(path), parse_float=Decimal)


def one_file(directory, pattern):
    matches = list(directory.glob(pattern))
    if len(matches) != 1:
        raise ValueError("预期有且仅有一份冻结证据")
    return matches[0]


def binary_ledger(raw):
    if not raw or len(raw) % 16:
        raise ValueError("向量账本记录不完整")
    reservations = [amount for timestamp, amount in struct.iter_unpack(">qq", raw) if timestamp > 0 and amount > 0]
    if len(reservations) != len(raw) // 16:
        raise ValueError("向量账本存在异常预占")
    return len(reservations), sum(reservations) * NANO_USD


def assistant_ledger(raw):
    if not raw.endswith(b"\n"):
        raise ValueError("助手账本记录不完整")
    reservations = {}
    for line in raw.decode("ascii").splitlines():
        identifier, _, amount = line.split("\t")
        value = Decimal(amount)
        if not identifier or identifier in reservations or not value.is_finite() or value <= 0:
            raise ValueError("助手账本存在异常或重复预占")
        reservations[identifier] = value
    return reservations


def closed_receipts(directory, prefix=""):
    starts = {path.stem: path for path in directory.glob(f"{prefix}*.started")}
    receipts = {path.stem: path for path in directory.glob(f"{prefix}*.json")}
    if starts.keys() != receipts.keys() or not receipts:
        raise ValueError("一次性派发标记和用量回执不一致")
    for marker in starts.values():
        private_bytes(marker)
    return {key: private_json(path) for key, path in receipts.items()}


def account_a(root):
    raw = private_bytes(one_file(root / "ledger", "*.ledger"))
    calls, reserved = binary_ledger(raw)
    receipts = private_json(root / "a-embedding-accounting-receipt.json")
    rate = private_json(root / "a-grant.private.json")["limits"]["nanoUsdPerInputToken"]
    _, *data = (json.loads(line) for line in private_bytes(one_file(root / "journal", "*.jsonl")).splitlines())
    attempts = [entry["locator"] for entry in data if "inputTokens" not in entry]
    usage = {entry["locator"]: entry["inputTokens"] for entry in data if "inputTokens" in entry}
    if (len(data) != 2 * calls or len(attempts) != calls or len(set(attempts)) != calls
            or set(attempts) != usage.keys() or any(entry["attempt"] != 1 for entry in data)):
        raise ValueError("A 的逐片派发与回执无法配对")
    inputs = sum(usage.values())
    estimate = embedding_estimate(inputs, rate, receipts["estimatedUsdAtPublicRate"])
    return account(calls, reserved, receipts["providerReceipts"], inputs, receipts["providerInputTokens"], 0,
                   estimate, Decimal(receipts["reservedUsd"]))


def account_b(root):
    raw = private_bytes(one_file(root / "b-embedding-ledger", "*.ledger"))
    calls, reserved = binary_ledger(raw)
    report = private_json(root / "b-actual-receipt.json")
    receipts = closed_receipts(root / "b-query-dispatch")
    rate = private_json(root / "b-grant.private.json")["limits"]["nanoUsdPerInputToken"]
    if (sha256(raw).hexdigest() != report["ledgerSha256"] or calls != report["requests"] or len(receipts) != calls
            or any(key != row["querySha256"] for key, row in receipts.items())):
        raise ValueError("B 的逐次派发与账本摘要不一致")
    inputs = sum(row["inputTokens"] for row in receipts.values())
    estimate = embedding_estimate(inputs, rate, report["estimateUsd"])
    return account(calls, reserved, report["success"], inputs, report["inputTokens"], 0,
                   estimate, Decimal(report["prepaidUpperUsd"]))


def account_c(root):
    ledger = assistant_ledger(private_bytes(root / "receipts/answer.ledger"))
    receipts = closed_receipts(root / "receipts", "r83-c-")
    report = private_json(root / "final-c-receipt.private.json")["paidTotals"]
    input_tokens = sum(row["inputTokens"] for row in receipts.values())
    output_tokens = sum(row["outputTokens"] for row in receipts.values())
    estimated = sum(row["estimatedUsd"] for row in receipts.values())
    if (ledger.keys() != receipts.keys() or any(row["reservedUsd"] != ledger[key] or not row["providerResponseId"]
                                              for key, row in receipts.items())
            or len({row["providerResponseId"] for row in receipts.values()}) != len(receipts)
            or output_tokens != report["outputTokens"] or estimated != Decimal(report["estimatedUsd"])):
        raise ValueError("C 的逐次派发、用量与预占不一致")
    return account(len(ledger), sum(ledger.values()), report["requests"], input_tokens, report["inputTokens"],
                   output_tokens, estimated, Decimal(report["reservedUsd"]))


def account_d(root):
    directory = root / "authorization/d-openai-r83-ledger"
    ledger = assistant_ledger(private_bytes(directory / "tool-selection.tsv"))
    marker = Decimal(private_bytes(directory / "paid.started").decode("ascii").strip())
    grant, = private_json(directory / "approval.private.json")["grants"]
    reply = private_json(root / "runtime/aps-paid-3/aps-provider-receipt.private.json")
    if (not marker.is_finite() or marker <= 0 or list(ledger) != [grant["id"]]
            or grant["maxRequestsTotal"] != 1 or ledger[grant["id"]] > Decimal(grant["totalUsd"])
            or reply["http"] != 200 or reply["answer"].get("selectionModel") is not None
            or reply["answer"]["selectionFailure"] != "V2_MODEL_REMOTE_UNAVAILABLE"):
        raise ValueError("D 的预占标记或本机降级回执不一致")
    return {"reservations": 1, "usageReceipts": 0, "unknown": 1, "inputTokens": None, "outputTokens": None,
            "estimatedUsd": None, "reservedUsd": ledger[grant["id"]], "assistantHttpStatus": 200,
            "assistantErrorCode": "V2_MODEL_REMOTE_UNAVAILABLE", "upstreamHttpStatus": None,
            "upstreamErrorCategory": "UNCLASSIFIED_REMOTE_FAILURE", "automaticRetries": 0}


def embedding_estimate(inputs, rate, reported):
    estimate = inputs * rate * NANO_USD
    if estimate != Decimal(reported):
        raise ValueError("向量用量估算与历史批准费率不一致")
    return estimate


def account(calls, reserve, expected_receipts, inputs, expected_inputs, outputs, estimate, expected_reserve):
    if (calls != expected_receipts or inputs != expected_inputs or reserve != expected_reserve
            or not 0 < estimate <= reserve):
        raise ValueError("历史账本、用量或费用汇总不一致")
    return {"reservations": calls, "usageReceipts": expected_receipts, "unknown": 0, "inputTokens": inputs,
            "outputTokens": outputs, "estimatedUsd": estimate, "reservedUsd": reserve, "automaticRetries": 0}


def as_usd(value):
    return format(value.quantize(USD_REPORT_PRECISION), "f")


def reconcile(root):
    auth = root / "authorization"
    lanes = {"A": account_a(auth / "a-execution"), "B": account_b(auth),
             "C": account_c(auth / "c-execution"), "D": account_d(root)}
    total = {key: sum(row[key] for row in lanes.values()) for key in ("reservations", "usageReceipts", "unknown")}
    total.update(knownEstimatedUsd=as_usd(sum(row["estimatedUsd"] for row in lanes.values()
                                             if row["estimatedUsd"] is not None)),
                 reservedUsd=as_usd(sum(row["reservedUsd"] for row in lanes.values())))
    for lane in lanes.values():
        for key in ("estimatedUsd", "reservedUsd"):
            if lane[key] is not None:
                lane[key] = as_usd(lane[key])
    return {"purposes": lanes, "total": total, "providerInvoiceReconciled": False, "newProviderRequests": 0}


def review_form(row):
    if row["chunkPath"] == "/body/counterexample":
        return "exception"
    return {"RULE": "rule", "FLOW": "process", "SCENARIO": "process", "UX_PATTERN": "design",
            "FUNCTION": "design", "TECHNIQUE": "design", "DOMAIN_MODEL": "design",
            "ACCESS_PATTERN": "design"}.get(row["knowledgeType"], "supporting")


def round_robin(buckets):
    pending = deque(iter(bucket) for bucket in buckets)
    while pending:
        bucket = pending.popleft()
        value = next(bucket, None)
        if value is not None:
            yield value
            pending.append(bucket)


def candidates(audit, limit):
    """按领域、业务任务类型及长度轮转，供编辑核验来源和代表性。"""
    buckets = defaultdict(lambda: defaultdict(list))
    for row in audit["fragments"]:
        reference = row["locator"].rpartition("#")[0]
        if (row["status"] != "PENDING_FIELD_PERMISSION" or row["contentMarkers"]
                or audit["references"][reference]["sourceRestrictions"]):
            continue
        length = "short" if row["inputTokenUpperBound"] <= 160 else "long"
        buckets[row["domain"]][review_form(row), length].append(row)

    def ranked(rows):
        return sorted(rows, key=lambda row: sha256(f'R83-next-review-v1|{row["locator"]}'.encode()).digest())

    def domain_rows(domain):
        strata = buckets[domain]
        order = sorted(strata, key=lambda key: sha256(f"R83-next-review-v1|{domain}|{key}".encode()).digest())
        return round_robin(ranked(strata[key]) for key in order)

    domains = sorted(buckets, key=lambda domain: sha256(f"R83-next-review-v1|{domain}".encode()).digest())
    selected, cards = [], set()
    for row in round_robin(domain_rows(domain) for domain in domains):
        reference = row["locator"].rpartition("#")[0]
        if reference in cards:
            continue
        cards.add(reference)
        selected.append({key: row[key] for key in ("locator", "inputSha256", "textSha256", "fields", "chunkPath",
                                                   "startOffset", "endOffset", "inputTokenUpperBound", "topic",
                                                   "domain", "knowledgeType")} | {
            "reviewForm": review_form(row), "fieldPermission": "PENDING", "status": "LOCAL_REVIEW_ONLY",
        })
        if len(selected) == limit:
            break
    return selected


def review_manifest(path, limit):
    raw = private_bytes(path)
    if sha256(raw).hexdigest() != AUDIT_SHA256:
        raise ValueError("R83 冻结字段清单摘要不一致")
    audit = json.loads(raw)
    selected = candidates(audit, limit)
    input_bound = sum(row["inputTokenUpperBound"] for row in selected)
    summary = {"candidateCards": len(selected), "domains": len({row["domain"] for row in selected}),
               "topics": len({row["topic"] for row in selected}),
               "forms": dict(sorted(Counter(row["reviewForm"] for row in selected).items())),
               "inputTokenUpperBound": input_bound,
               "maxInputTokenUpperBound": max((row["inputTokenUpperBound"] for row in selected), default=0),
               "shortAtMost160Bytes": sum(row["inputTokenUpperBound"] <= 160 for row in selected),
               "authorizedRequests": 0}
    return {"status": "LOCAL_REVIEW_ONLY", "sourceAuditSha256": AUDIT_SHA256, "authority": audit["authority"],
            "summary": summary, "candidates": selected}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("evidence_root", type=Path, help="私有 r83-quality 证据目录")
    parser.add_argument("--candidate-output", type=Path, help="存放待审候选的新私有 JSON 文件")
    parser.add_argument("--candidate-limit", type=int, choices=range(100, 301), default=150, metavar="100..300")
    args = parser.parse_args()
    try:
        result = reconcile(args.evidence_root)
        if args.candidate_output:
            manifest = review_manifest(args.evidence_root / "authorization/a-fragment-field-source-audit.json",
                                       args.candidate_limit)
            with os.fdopen(os.open(args.candidate_output, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600),
                           "w", encoding="utf-8") as stream:
                json.dump(manifest, stream, ensure_ascii=False, indent=2)
                stream.write("\n")
            result["candidateReview"] = manifest["summary"]
    except (OSError, TypeError, ValueError, KeyError, ArithmeticError):
        print("R83 离线对账或审阅清单生成失败。请核对私有文件、权限和冻结凭证。", file=sys.stderr)
        parser.exit(1)
    print(json.dumps(result, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
