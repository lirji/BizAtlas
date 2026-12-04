"""将独立题集和两类机器回执核对后生成受限的逐题人工评审表。"""

import argparse
import hashlib
from importlib import import_module
import json
import os
from pathlib import Path
import re


DIMENSIONS = (
    "业务理解", "知识检索", "知识组合", "业务规则", "确定性计算", "工具调用", "引用", "完整答案",
)
SHA256 = re.compile(r"[0-9a-f]{64}")
COMMIT = re.compile(r"[0-9a-f]{40}")


def read_record(path):
    raw = path.read_bytes()
    return json.loads(raw), hashlib.sha256(raw).hexdigest()


def checked_rows(rows, questions, name):
    by_id = {row["id"]: row for row in rows}
    if len(rows) != len(by_id) or set(by_id) != set(questions):
        raise ValueError(f"{name}必须与封存题集逐题对应且编号唯一")
    return by_id


def prepare(candidate_path, seal_path, corpus_path, search_path, assistant_path):
    candidate, candidate_sha = read_record(candidate_path)
    seal, seal_sha = read_record(seal_path)
    sequence = candidate["release"]["sequence"]
    if (type(sequence) is not int or sequence < 1 or not COMMIT.fullmatch(candidate["commit"])
            or not candidate["jars"] or not candidate["configurationAndSnapshotSha256"]
            or any(not SHA256.fullmatch(value) for field in ("jars", "configurationAndSnapshotSha256")
                   for value in candidate[field].values())):
        raise ValueError("候选清单必须绑定提交、精确发行、制品和配置摘要")

    validate = import_module("verify-global-search").independent_cases
    questions, corpus_sha = validate(corpus_path, sequence)
    if seal["candidateSha256"] != candidate_sha or seal["corpusSha256"] != corpus_sha:
        raise ValueError("候选或题集与评审签收摘要不符")
    required = ("reviewer", "role", "targetEnvironment", "runtimeConfigSha256", "indexSha256",
                "scoringSheetSha256", "modelAuthorization", "sealedAt")
    if (any(not isinstance(seal.get(field), str) or not seal[field].strip() for field in required)
            or any(not SHA256.fullmatch(seal[field]) for field in required if field.endswith("Sha256"))):
        raise ValueError("签收需记录评审人、运行角色、环境、索引、实际配置、评分表及模型授权")

    search_report, search_sha = read_record(search_path)
    answer_report, answer_sha = read_record(assistant_path)
    search = search_report["quality"]["independent"]
    if (search["corpusSha256"] != corpus_sha or answer_report["corpusSha256"] != corpus_sha
            or answer_report["sequence"] != sequence):
        raise ValueError("机器回执与封存题集或精确发行不符")
    if any(receipt.get("evidenceVerification") != "EXACT_DETAIL_SAME_READER" for receipt in (search, answer_report)):
        raise ValueError("逐题评审需要已执行同角色精确正文回读的机器回执")
    if answer_report["httpErrors"] != 0:
        raise ValueError("助手机器回执含失败请求，复验后再生成评审表")
    ids = [case["id"] for case in questions]
    results = checked_rows(search["queries"], ids, "搜索回执")
    answers = checked_rows(answer_report["cases"], ids, "助手回执")
    rows = []
    for case in questions:
        key = case["id"]
        result, answer = results[key], answers[key]
        if any(answer[field] != 200 for field in ("searchHttp", "answerHttp")):
            raise ValueError(f"第 {key} 题的助手机器回执含失败请求")
        if (result["category"] != case["category"] or set(result["ranks"]) != set(case["evidence"])
                or sorted(answer["expected"]) != sorted(case["evidence"])):
            raise ValueError(f"第 {key} 题的领域或预期证据与封存题集不符")
        rows.append({"id": key, "category": case["category"], "expectedEvidence": case["evidence"],
                     "searchFirstFour": result["firstFour"], "expectedEvidenceRanks": result["ranks"],
                     "searchEvidenceReadHttp": result["evidenceReadHttp"], "assistantRetrieved": answer["retrieved"],
                     "assistantSelected": answer["selected"], "assistantSelectedEvidenceReadHttp": answer["selectedEvidenceReadHttp"],
                     "assistantSelectedOutsideKeywordResults": answer["selectedOutsideKeywordResults"],
                     "assistantSupportedPoints": answer["supportedAnswerPoints"], "assistantStatus": answer["status"],
                     "answerHttp": answer["answerHttp"], "assistantMillis": answer["answerMillis"],
                     "review": {"dimensions": dict.fromkeys(DIMENSIONS), "ruleDecisions": [],
                                "conversationReceipt": None, "completeAnswer": None, "reason": None}})
    return {"state": "PENDING_INDEPENDENT_REVIEW", "release": candidate["release"], "commit": candidate["commit"],
            "candidateSha256": candidate_sha, "sealSha256": seal_sha, "corpusSha256": corpus_sha,
            "scoringSheetSha256": seal["scoringSheetSha256"], "searchReceiptSha256": search_sha,
            "assistantReceiptSha256": answer_sha, "cases": rows}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for option in ("candidate", "seal", "corpus", "search-receipt", "assistant-receipt", "output"):
        parser.add_argument("--" + option, type=Path, required=True)
    args = parser.parse_args()
    try:
        report = prepare(args.candidate, args.seal, args.corpus, args.search_receipt, args.assistant_receipt)
        # 预期证据供评审人本地核对，保留原回执且限制导出权限。
        with os.fdopen(os.open(args.output, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), "w",
                       encoding="utf-8") as output:
            json.dump(report, output, ensure_ascii=False, indent=2)
            output.write("\n")
    except (OSError, ValueError, KeyError, TypeError, AttributeError) as invalid:
        parser.error(str(invalid))


if __name__ == "__main__":
    main()
