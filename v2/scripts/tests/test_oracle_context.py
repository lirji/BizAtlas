"""核对离线证据的边界、拒答和逐项引用。"""
from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from grounded_reasoning import audit, packets, validate
from oracle_context import inputs, keyed, read, write


class OracleContextTest(unittest.TestCase):
    def setUp(self):
        self.ref = "rule.example.x@1"
        self.card = {"reference": {"knowledgeId": "rule.example.x", "sequence": 83, "version": 1},
                     "excerpt": "规则原句。"}
        self.row = {"answer": {"sequence": 83, "evidence": [self.card]}}
        self.rows = {"a": self.row}
        self.packet = {"n": 1, "evidence": {"1": "规则原句。"}}
        self.record = {"id": "a", "refs": [self.ref], "trial": None}

    def plan(self, refs):
        return inputs(self.rows, {self.ref: self.card}, self.rows,
                      {"a": {"refs": refs, "marks": "secret", "note": "secret"}})

    def test_refusal_control_keeps_distractors_without_grading_data(self):
        self.assertEqual([self.ref], self.plan([])[0]["A"])
        self.assertNotIn("secret", repr(self.plan([self.ref])))
        with self.assertRaises(ValueError):
            self.plan([self.ref] * 2)
        with self.assertRaises(ValueError):
            keyed([{"id": "a"}] * 2)

    def test_cross_release_and_mismatched_tool_are_rejected(self):
        self.card["reference"]["sequence"] = 82
        with self.assertRaises(ValueError):
            self.plan([self.ref])
        self.card["reference"]["sequence"] = 83
        self.row["answer"]["businessTools"] = {
            "formula": {"receipt": {"reference": dict(self.card["reference"], version=2)}}}
        with self.assertRaises(ValueError):
            self.plan([self.ref])

    def test_structural_success_is_pending_review(self):
        result = validate(self.packet, self.record, [1, "RULE", [["业务判断", [1]]], []])
        self.assertEqual("PENDING", result["review"])
        self.assertEqual(self.ref, result["claims"][0]["sources"][0]["ref"])
        for bad in ([True], [0], [2], [], [1, 1], ["1"]):
            with self.assertRaises(ValueError):
                validate(self.packet, self.record, [1, "RULE", [["业务判断", bad]], []])

    def test_no_individual_confirmation_without_receipt(self):
        for response in ([1, "FACT", [["已完成", [1]]], []], [1, "INSUFFICIENT", [], []],
                         [1, "INSUFFICIENT", [["已完成", [1]]], ["凭证"]],
                         [1, "TRIAL", [["已完成", [1]]], []], [2, "RULE", [["规则", [1]]], []]):
            with self.assertRaises(ValueError):
                validate(self.packet, self.record, response)
        result = validate(self.packet, self.record, [1, "INSUFFICIENT", [], ["订单回执"]])
        self.assertEqual([], result["claims"])

    def test_invalid_output_keeps_denominator_and_mutated_inputs_fail(self):
        from hashlib import sha256
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            write(root / "inputs.json", [self.packet])
            write(root / "baseline.json", [self.record])
            write(root / "digest.json", {p.name: sha256(p.read_bytes()).hexdigest() for p in root.iterdir()})
            write(root / "answers.json", [None])
            audit(root, root / "answers.json", root / "audit.json")
            self.assertEqual("INVALID", read(root / "audit.json")[0]["status"])
            (root / "inputs.json").write_text("[]")
            with self.assertRaises(ValueError):
                packets(root)

    def test_hybrid_supplement_protects_decision_evidence(self):
        from oracle_context import supplement
        selected = ["case.shop.x@1", "metric.shop.y@1", "rule.shop.z@1", "scn.shop.u@1"]
        pool = {"B": ["rule.shop.x@2"], "C": [], "D": ["flow.shop.other@1"]}
        self.assertEqual(selected[:3] + ["rule.shop.x@2"], supplement(selected, pool))
        self.assertEqual(selected[:3], supplement(selected[:3], pool))

    def test_model_receipt_identity_and_failure_denominators(self):
        from importlib import import_module
        from unittest.mock import patch
        from grounded_reasoning import run
        transport = import_module("evaluate-local-synthesis")
        with patch.object(transport, "HTTPConnection") as connection:
            response = connection.return_value.getresponse.return_value
            response.status = 200
            response.__iter__.return_value = [b'{"model":"qwen3:14b","message":{"content":"[]"},"done":true,'
                                              b'"prompt_eval_count":5,"eval_count":1,"done_reason":"stop"}']
            result = transport.generate(1234, {"model": "qwen3:14b"}, 1)
            self.assertEqual("qwen3:14b", result["model"])
        rows = [(dict(self.packet, n=n), self.record) for n in range(1, 4)]
        with tempfile.TemporaryDirectory() as tmp, patch("grounded_reasoning.packets", return_value=rows), \
                patch.object(transport, "generate", side_effect=[TimeoutError(), transport.ModelMismatch()]) as send:
            folder = Path(tmp) / "run"
            run(Path(tmp), "qwen3:14b", 1234, folder)
            self.assertEqual(2, send.call_count)
            self.assertEqual("NOT_SENT", read(folder / "3.json")["failure"])
            self.assertEqual(["INVALID"] * 3, [row["status"] for row in read(folder / "audit.json")])

    def test_title_selector_preserves_fixed_path_and_rejects_duplicates(self):
        from compare_title_selection import selection
        item = ("a", ["x", "y"], {"n": 1, "fixed": True})
        self.assertEqual(["x", "y"], selection([item], [[1, [1, 2]]])[0]["refs"])
        for wrong in ([2, 1], [1, 1], [True, 2], [1, 3]):
            with self.assertRaises(ValueError):
                selection([item], [[1, wrong]])

    def test_review_cannot_use_draft_as_source(self):
        from grounded_reasoning import revision
        rows = [(self.packet, self.record)]
        draft = [1, "RULE", [["草稿", [1]]], []]
        packet, record = revision(rows, [draft])[0]
        self.assertEqual(draft, packet["draft"])
        with self.assertRaises(ValueError):
            validate(packet, record, [1, "RULE", [["把草稿当第二个来源", [2]]], []])
        with self.assertRaises(ValueError):
            revision(rows, [])

    def test_fixed_questions_strip_grading_and_keep_distractors(self):
        from oracle_context import fixed_plan
        item = {"id": "one", "question": "究竟发生了吗？", "requiredPoints": ["secret"],
                "expectedStatus": "INSUFFICIENT_EVIDENCE", "evidence": [self.ref]}
        rows, plan = fixed_plan([item], {self.ref: self.card})
        self.assertEqual({"one": {"question": item["question"]}}, rows)
        self.assertEqual([self.ref], plan[0]["A"])
        self.assertNotIn("secret", repr(plan))
        for refs in ([], [self.ref] * 2, ["rule.unknown@1"]):
            with self.assertRaises(ValueError):
                fixed_plan([{**item, "evidence": refs}], {self.ref: self.card})
