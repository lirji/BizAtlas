"""局部修订的冻结、条件保留和失败分母。"""
from hashlib import sha256
from importlib import import_module
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from claim_repair import apply_review, repair_one, run
from oracle_context import read, write


class ClaimRepairTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.row = {"n": 1, "question": "工时如何核对？", "evidence": {
            "1": "按适用的营业日历核对暂停条件。", "2": "核对实际取消数量。"}}
        self.record = {"id": "a", "refs": ["rule.clock@1", "rule.count@1"], "trial": None}
        self.draft = [1, "RULE", [["按适用的营业日历核对暂停条件，直接执行。", [1]],
                                  ["核对实际取消数量。", [2]]], ["待核凭据"]]
        self.edit = [1, "直接执行", "执行前待核", [1], "来源缺少批准记录"]
        write(self.root / "inputs.json", [self.row])
        write(self.root / "baseline.json", [self.record])
        write(self.root / "digest.json", {p.name: sha256(p.read_bytes()).hexdigest() for p in self.root.iterdir()})
        write(self.root / "draft", [self.draft])
        self.manifest = {"baselineSha256": self.digest("baseline.json"),
                         "inputsSha256": self.digest("inputs.json"), "answersSha256": self.digest("draft"),
                         "rows": [[1, [self.edit]]]}

    def digest(self, name):
        return sha256((self.root / name).read_bytes()).hexdigest()

    def apply(self, dest, choices=None):
        apply_review(self.root, self.root / "draft", self.root / "edits", self.root / dest, choices)

    def test_keeps_untouched_conditions_and_missing_fields(self):
        result = repair_one(self.row, self.record, self.draft, [1, [self.edit]])
        self.assertEqual("按适用的营业日历核对暂停条件，执行前待核。", result[2][0][0])
        self.assertEqual(self.draft[2][1], result[2][1])
        self.assertEqual(self.draft[3], result[3])
        self.assertEqual("按适用的营业日历核对暂停条件，直接执行。", self.draft[2][0][0])
        self.assertEqual(self.draft, repair_one(self.row, self.record, self.draft, [1, []]))

    def test_refuses_loss_of_source_phrases_and_logic(self):
        for pos, old, new in [(1, "营业日历", "案例"), (2, "取消数量", "取消结果"),
                              (1, "直接执行", "须等待3天"), (1, "直接执行", "不可执行"),
                              (1, self.draft[2][0][0], "整个替换"), (1, "错字", "其他")]:
            with self.assertRaises(ValueError):
                repair_one(self.row, self.record, self.draft, [1, [[pos, old, new, [1], "核查"]]])
        self.draft[2][0][0] = "甲甲甲"
        with self.assertRaises(ValueError):
            repair_one(self.row, self.record, self.draft, [1, [[1, "甲甲", "乙", [1], "重复"]]])

    def test_locks_tools_and_refusals(self):
        for row, record in (([1, "INSUFFICIENT", [], ["单据"]], self.record),
                            ([1, "TRIAL", [["结果待核", [1]]], []], dict(self.record, refs=["trial"], trial=True))):
            self.assertEqual(row, repair_one(self.row, record, row, [1, []]))
            with self.assertRaises(ValueError):
                repair_one(self.row, record, row, [1, [self.edit]])

    def test_rejects_stale_inputs_and_drafts(self):
        for key in ("inputsSha256", "answersSha256", "baselineSha256"):
            with self.subTest(key=key):
                (self.root / "edits").unlink(missing_ok=True)
                write(self.root / "edits", {**self.manifest, key: "old"})
                with self.assertRaises(ValueError):
                    self.apply("out")
                self.assertFalse((self.root / "out").exists())

    def test_malformed_edit_rolls_back_whole_question(self):
        for i, proposal in enumerate(([1, [self.edit, [2, "", "", [3], "越界"]]], [True, []],
                                      [1, [self.edit, self.edit]], [1, [[1, "", "", [True], "类型"]]], None)):
            (self.root / "edits").unlink(missing_ok=True)
            write(self.root / "edits", {**self.manifest, "rows": [proposal]})
            self.apply(str(i))
            out = self.root / str(i)
            self.assertEqual([self.draft], read(out / "answers.json"))
            self.assertEqual("HELD", read(out / "changes.json")[0]["state"])
            self.assertEqual("PENDING", read(out / "audit.json")[0]["review"])

    def test_external_decision_cannot_rewrite_or_skip(self):
        write(self.root / "edits", self.manifest)
        self.apply("candidate")
        stamp = {**self.manifest, "candidateSha256": self.digest("candidate/answers.json")}
        votes = self.root / "votes"
        write(votes, {**stamp, "rows": [[1, 1, False, "保留原有约束"]]})
        self.apply("output", votes)
        self.assertEqual([self.draft], read(self.root / "output/answers.json"))
        for broken in ({"rows": []}, {"baselineSha256": "old"}, {"candidateSha256": "wrong"}, {"rows": [[1, 1, "替换", "改写"]]},
                       {"rows": [[1, 1, True, "保留"], [1, 2, False, "未变动"]]}):
            votes.unlink()
            write(votes, {**stamp, "rows": [[1, 1, True, "允许"]], **broken})
            with self.assertRaises(ValueError):
                self.apply("bad", votes)

    def test_failed_model_reply_preserves_denominator(self):
        transport = import_module("evaluate-local-synthesis")
        with patch.object(transport, "generate", side_effect=TimeoutError()):
            run(self.root, self.root / "draft", self.root / "run", "qwen3:8b", 1111)
        self.assertEqual([self.draft], read(self.root / "run/result/answers.json"))
        self.assertEqual("HELD", read(self.root / "run/result/changes.json")[0]["state"])

    def test_same_inputs_with_refrozen_version_are_not_interchangeable(self):
        write(self.root / "edits", self.manifest)
        baseline = self.root / "baseline.json"
        baseline.write_text(baseline.read_text().replace("rule.clock@1", "rule.clock@2"))
        digest = read(self.root / "digest.json")
        digest["baseline.json"] = self.digest("baseline.json")
        (self.root / "digest.json").unlink()
        write(self.root / "digest.json", digest)
        with self.assertRaises(ValueError):
            self.apply("bad")

    def test_quantity_units_cannot_be_changed(self):
        for old, new in (("10 件", "10 元"), ("三十枚", "五十枚"), ("1 小时", "1 分钟")):
            self.draft[2][0][0] = "超过 " + old + " 时需核验。"
            with self.assertRaises(ValueError):
                repair_one(self.row, self.record, self.draft, [1, [[1, old, new, [1], "换算"]]])

    def test_rule_call_replays_and_locked_paths_never_leave_process(self):
        transport = import_module("evaluate-local-synthesis")
        packets = [self.row, {"n": 2, "question": "试算", "evidence": {"1": {"value": 10}}},
                   {"n": 3, "question": "真实记录", "evidence": {}}]
        records = [self.record, {"id": "b", "refs": ["trial"], "trial": True},
                   {"id": "c", "refs": [], "trial": None}]
        drafts = [self.draft, [2, "TRIAL", [["10", [1]]], []], [3, "INSUFFICIENT", [], ["需原单"]]]
        folder = self.root / "three"
        folder.mkdir()
        write(folder / "inputs.json", packets)
        write(folder / "baseline.json", records)
        write(folder / "digest.json", {p.name: sha256(p.read_bytes()).hexdigest() for p in folder.iterdir()})
        write(folder / "draft", drafts)
        response = {"text": '[1,[[1,"直接执行","执行前待核",[1],"缺批准"]]]', "finishReason": "stop"}
        with patch.object(transport, "generate", return_value=response) as call:
            run(folder, folder / "draft", folder / "run", "qwen3:8b", 1111)
            self.assertEqual(1, call.call_count)
        apply_review(folder, folder / "draft", folder / "run/edits.json", folder / "replay")
        result = read(folder / "replay/answers.json")
        self.assertEqual(read(folder / "run/result/answers.json"), result)
        self.assertNotEqual(drafts[0], result[0])
        self.assertEqual(drafts[1:], result[1:])
