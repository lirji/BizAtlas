"""R81 开发评测的分母、真实回执、人工评分和授权边界。"""

import base64
from copy import deepcopy
from http.server import BaseHTTPRequestHandler, HTTPServer
from importlib import import_module
import json
from pathlib import Path
import sys
from threading import Thread
import unittest
from urllib.parse import parse_qs, urlsplit


sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
bench = import_module("evaluate-ai-development")


class DevelopmentEvaluationTest(unittest.TestCase):
    def test_frozen_exact_cards_and_domain_coverage(self):
        cases, digest = bench.load_cases(bench.DEFAULT_CORPUS)
        self.assertEqual(37, len(cases))
        self.assertEqual(34, sum(bool(case["evidence"]) for case in cases))
        self.assertEqual(2, sum("calculation" in case for case in cases))
        self.assertEqual(99, sum(len(case["requiredPoints"]) for case in cases if case["evidence"]))
        self.assertEqual({"ecommerce", "marketing", "search-ads", "manufacturing", "enterprise", "planning",
                          "insufficient-evidence"}, {case["category"] for case in cases})
        self.assertEqual(64, len(digest))
        frozen, _ = bench.search.load_cases(bench.search.CORPORA["independentR81"])
        self.assertFalse({case["question"] for case in cases} & {case["question"] for case in frozen})

    def test_recall_mrr_and_ndcg_do_not_confuse_hits_and_evidence(self):
        metrics = bench.ranking_metrics([{"ranks": {"proof.a@1": 1, "proof.b@1": 12}},
                                         {"ranks": {"proof.c@1": None}}, {"ranks": {}}])
        self.assertEqual(2, metrics["rankedCases"])
        self.assertEqual(1, metrics["insufficientEvidenceCases"])
        self.assertEqual(1, metrics["hitAt4"])
        self.assertEqual(0.25, metrics["recallAt4"])
        self.assertEqual(0.5, metrics["recallAt20"])
        self.assertEqual(0.5, metrics["mrrAt4"])
        self.assertGreater(metrics["ndcgAt20"], metrics["ndcgAt4"])
        self.assertIsNone(bench.ranking_metrics([{"ranks": {}}])["recallAt4"])

    def test_remote_scope_is_rejected_even_in_alternate_claim(self):
        def token(**payload):
            value = base64.urlsafe_b64encode(json.dumps(payload).encode()).decode().rstrip("=")
            return f"header.{value}.signature"

        bench.verify_local_token(token(scope="assistant.explain knowledge.search.read", scp=["assistant.calculate"]))
        for claim in ({"scope": "assistant.model.external"}, {"scp": ["assistant.model.openai"]},
                      {"scope": "search.embedding.external"}, {"scope": "search.rerank.external"}):
            with self.assertRaisesRegex(ValueError, "无外发"):
                bench.verify_local_token(token(**claim))

    def test_progress_completion_and_exact_citation_are_measured_separately(self):
        ref = {"sequence": 81, "knowledgeId": "fixture.ref", "version": 1}
        phrase = "只有同一版本复查后才能披露"
        result = {"sequence": 81, "status": "REFERENCES", "evidence": [{"reference": ref, "excerpt": phrase}],
                  "points": [{"reference": ref, "text": "检查来源和当前政策", "quote": phrase}]}

        class Fixture(BaseHTTPRequestHandler):
            def log_message(self, *_):
                pass

            def do_POST(self):
                self.rfile.read(int(self.headers["Content-Length"]))
                self.send_response(200)
                self.send_header("Content-Type", "text/event-stream")
                self.end_headers()
                self.wfile.write(b"event:progress\ndata:SEARCHING\n\n")
                self.wfile.write(b"event:answer\ndata:" + json.dumps(result).encode() + b"\n\n")

        with HTTPServer(("127.0.0.1", 0), Fixture) as server:
            thread = Thread(target=server.serve_forever)
            thread.start()
            try:
                timing, received = bench.answer_stream(f"http://127.0.0.1:{server.server_port}", "fixture", "核对")
            finally:
                server.shutdown()
                thread.join()
        detail = json.dumps({"reference": ref, "purpose": "EXPLORATION"}).encode()
        row = bench.inspect_answer(lambda *_: detail, timing, received)
        self.assertLessEqual(row["firstProgressMillis"], row["completionMillis"])
        self.assertEqual({"fixture.ref@1": 200}, row["citations"])
        self.assertEqual({"fixture.ref@1": None}, row["excerptTruncated"])
        self.assertEqual(1, row["supportedPoints"])

    def test_answer_checks_surrogate_pair_location_and_rejects_out_of_range_offsets(self):
        ref = {"sequence": 81, "knowledgeId": "fixture.ref", "version": 1}
        quote = "需要先核对完整的证据"
        location = {"startCodePoint": 2, "endCodePoint": 2 + len(quote), "inputSha256": "a" * 64}
        result = {"sequence": 81, "status": "REFERENCES",
                  "evidence": [{"reference": ref, "excerpt": f"🧾。{quote}"}],
                  "points": [{"reference": ref, "text": "核对证据", "quote": quote, "kind": "VERIFICATION",
                              "sourceLocation": location}]}
        detail = json.dumps({"reference": ref, "purpose": "EXPLORATION"}).encode()
        valid = bench.inspect_answer(lambda *_: detail, {}, result)
        self.assertEqual(1, valid["validPointLocations"])
        self.assertEqual(1, valid["supportedPoints"])
        location["endCodePoint"] += 1
        invalid = bench.inspect_answer(lambda *_: detail, {}, result)
        self.assertEqual(1, invalid["checkedPointLocations"])
        self.assertEqual(0, invalid["validPointLocations"])
        self.assertEqual(0, invalid["supportedPoints"])

    def test_accepts_the_full_business_answer_quote_budget(self):
        ref = {"sequence": 81, "knowledgeId": "fixture.reference", "version": 1}
        quotes = [f"核对第 {index} 项业务凭据和适用条件。" for index in range(10)]
        excerpt = "".join(quotes)

        def fetch(*_):
            return json.dumps({"reference": ref, "purpose": "EXPLORATION"}).encode()

        answer = {"sequence": 81, "status": "REFERENCES", "evidence": [{"reference": ref, "excerpt": excerpt}],
                  "points": [{"reference": ref, "text": quote, "quote": quote, "kind": "VERIFICATION"}
                             for quote in quotes]}
        self.assertEqual(10, bench.inspect_answer(fetch, {}, answer)["supportedPoints"])
        answer["points"].append(answer["points"][0])
        with self.assertRaises(ValueError):
            bench.inspect_answer(fetch, {}, answer)

    def test_empty_answer_omits_points_and_tracks_failed_model_usage_separately(self):
        def fetch(*_):
            self.fail("不应回读缺证回合中的空引用")

        result = {"sequence": 81, "status": "INSUFFICIENT_EVIDENCE", "evidence": []}
        row = bench.inspect_answer(fetch, {}, result)
        self.assertEqual([], row["points"])
        self.assertEqual(0, row["supportedPoints"])
        usage = {"inputTokens": 18, "outputTokens": 2, "estimatedCost": "0.00001", "currency": "USD"}
        invalid = {"sequence": 81, "status": "RETRIEVAL_ONLY", "evidence": [], "attemptedModelUsage": usage,
                   "fallbackReason": "MODEL_INVALID_OUTPUT"}
        fallback = bench.inspect_answer(fetch, {}, invalid)
        self.assertIsNone(fallback["model"])
        self.assertEqual(usage, fallback["attemptedModelUsage"])
        case = {"answer": fallback, "ranks": {}, "manualReview": {"requiredPoints": []},
                "expectedStatus": "INSUFFICIENT_EVIDENCE"}
        summary = bench.answer_summary([case])
        self.assertEqual(18, summary["reportedInputTokens"])
        self.assertEqual(2, summary["reportedOutputTokens"])
        self.assertEqual("0.00001", summary["reportedEstimatedCostUsd"])
        self.assertEqual(1, summary["reportedFailedGenerationUsageReceipts"])
        self.assertEqual(1, summary["retrievalOnly"])

    def test_refund_trial_does_not_allow_equal_amount_to_become_actual_refund(self):
        ref = {"sequence": 81, "knowledgeId": "rule.coupon.line-allocation", "version": 1}
        amounts = [{"type": amount_type, "line": line, "state": "CALCULATED", "currency": "CNY", "amount": value}
                   for amount_type, line, value in (("COUPON_ALLOCATION", 1, "10.00"),
                                                    ("COUPON_ALLOCATION", 2, "15"),
                                                    ("REFUND_BASE", 2, "75"))]
        amounts += [{"type": amount_type, "state": "UNKNOWN", "currency": "CNY"}
                    for amount_type in ("REFUND_DUE", "ACTUAL_REFUND", "CREDITED")]
        trial = {"reference": ref, "status": "CALCULATED", "amounts": amounts,
                 "conditionsToConfirm": ["核对原渠道回执"]}
        answer = {"businessTools": {"refundTrial": trial}, "citations": {"rule.coupon.line-allocation@1": 200},
                  "model": None}
        self.assertEqual("PASS", bench.refund_trial_regression(answer)["status"])
        trial["amounts"][4].update(state="CALCULATED", amount="75")
        failed = bench.refund_trial_regression(answer)
        self.assertEqual("FAIL", failed["status"])
        self.assertFalse(failed["checks"]["unknownSettlement"])
        self.assertEqual("NOT_OBSERVED", bench.refund_trial_regression({})["status"])

    def test_authorized_diagnostics_keep_first_twenty_metrics_and_report_comparability(self):
        ref = "fixture.ref"
        case = {"id": "fixture", "category": "enterprise", "question": "核对", "expectedStatus": "ANSWERABLE",
                "evidence": [f"{ref}@1", "fixture.missing@1"], "requiredPoints": ["核对同一版本"]}

        def hit(key):
            return {"ref": {"workspace": "reference", "id": key, "version": 1}}

        def fetch(path, *_):
            parsed = urlsplit(path)
            self.assertNotIn("/read/", parsed.path)
            next_page = "cursor" in parse_qs(parsed.query)
            page = {"sequence": 81, "policyEpoch": 81, "total": 21, "nextCursor": None if next_page else "fixture",
                    "items": [hit(ref)] if next_page else [hit(f"fixture.card-{i}") for i in range(20)]}
            return json.dumps(page).encode()

        def evidence_fetch(path, *_):
            parsed = urlsplit(path)
            self.assertIn("/read/", parsed.path)
            key = parsed.path.split("/")[-2]
            return json.dumps({"reference": {"sequence": 81, "knowledgeId": key, "version": 1},
                               "purpose": "EXPLORATION"}).encode()

        baseline = bench.measure([case], "abc", fetch, evidence_fetch=evidence_fetch)
        current = bench.measure([case], "abc", fetch, diagnostic_depth=75, evidence_fetch=evidence_fetch)
        self.assertEqual("loopback authority", current["runtime"]["exactReadEntry"])
        proof = current["queries"][0]["diagnosis"]["expectedEvidence"]
        self.assertEqual("RANK_AFTER_20", proof[f"{ref}@1"]["searchState"])
        self.assertEqual("ABSENT_FROM_AUTHORIZED_RESULTS", proof["fixture.missing@1"]["searchState"])
        self.assertEqual(21, proof[f"{ref}@1"]["observedRank"])
        self.assertEqual(0, current["search"]["hitAt20"])
        comparison = bench.compare(baseline, current, [case], "abc")
        self.assertEqual(0, comparison["rankingDelta"]["recallAt20"])
        self.assertEqual("OUTSIDE_OBSERVED_WINDOW",
                         comparison["queryChanges"][0]["before"]["expectedEvidence"][f"{ref}@1"]["searchState"])
        changed = deepcopy(current)
        changed["queries"][0]["policyEpoch"] = 82
        self.assertIsNone(bench.compare(baseline, changed, [case], "abc")["rankingDelta"])

    def test_rank_and_answer_stages_are_independent(self):
        refs = ["fixture.first@1", "fixture.next@1"]
        case = {"id": "fixture", "category": "demo", "expectedStatus": "ANSWERABLE", "evidence": refs}
        ranks = dict(zip(refs, [1, 6]))
        answer = {"status": "RETRIEVAL_ONLY", "citations": {refs[1]: 200},
                  "excerptTruncated": {refs[1]: True}, "points": []}
        row = {**case, "policyEpoch": 81, "ranks": ranks, "indexedCandidateRanks": ranks,
               "evidenceReadHttp": dict.fromkeys(refs, 200), "answer": answer, "observedCandidates": 20}
        report = {"release": 81, "corpusType": "DEVELOPMENT", "corpusSha256": "abc",
                  "cases": 1, "queries": [row], "search": {}}
        candidate = deepcopy(report)
        candidate["queries"][0]["answer"]["points"].append(
            {"reference": {"sequence": 81, "knowledgeId": "fixture.next", "version": 1}})
        result = bench.compare(report, candidate, [case], "abc")
        flow = report["search"]["expectedReferenceFlow"]
        self.assertEqual({"truncated": 1}, flow["readableCitedExcerpts"])
        self.assertEqual({"NOT_CITED": 1}, flow["bySearchState"]["TOP_4"])
        change = result["referenceChanges"][0]
        self.assertEqual([{"id": "fixture", "fields": ["points"]}], result["answerChanges"])
        self.assertEqual("CITED_WITHOUT_POINT", change["before"]["answerStage"])
        self.assertEqual("POINT_REFERENCED", change["after"]["answerStage"])
        self.assertEqual(6, change["after"]["observedRank"])
        del answer["points"]
        self.assertEqual("POINTS_UNOBSERVED", bench.answer_stage(answer, refs[1], 81))
        row["policyEpoch"] = 82
        self.assertIsNone(bench.compare(report, candidate, [case], "abc")["referenceChanges"])

    def test_later_release_preserves_frozen_references_and_scoring(self):
        case = {"id": "fixture", "release": 81, "category": "enterprise", "question": "核对",
                "expectedStatus": "ANSWERABLE", "evidence": ["fixture.ref@1", "fixture.absent@1"],
                "requiredPoints": ["核对同一版本"]}

        def fetch(path, *_):
            self.assertIn("/releases/83/", path)
            if "knowledge-page" in path:
                return json.dumps({"sequence": 83, "policyEpoch": 83, "total": 1,
                                   "items": [{"ref": {"workspace": "reference", "id": "fixture.ref",
                                                      "version": 1}}]}).encode()
            if "fixture.absent" in path:
                raise bench.HTTPError(path, 404, "Missing", None, None)
            return json.dumps({"reference": {"sequence": 83, "knowledgeId": "fixture.ref", "version": 1},
                               "purpose": "EXPLORATION"}).encode()

        receipt = bench.measure([case], "abc", fetch, sequence=83)
        self.assertEqual(83, receipt["release"])
        self.assertEqual(0.5, receipt["search"]["recallAt4"])
        self.assertEqual("EXACT_READ_NOT_FOUND",
                         receipt["queries"][0]["diagnosis"]["expectedEvidence"]["fixture.absent@1"]["searchState"])
        with self.assertRaisesRegex(ValueError, "同一冻结集"):
            bench.compare(receipt, receipt, [case], "abc")

    def test_review_refuses_unscored_rule_and_requires_no_unsupported_claims(self):
        case = {"id": "fixture", "expectedStatus": "ANSWERABLE", "requiredPoints": ["核对同一版本"]}
        outcome = {"criterion": "核对同一版本", "outcome": None}
        review = {"requiredPoints": [outcome], "unsupportedClaims": False}
        row = {"id": "fixture", "expectedStatus": "ANSWERABLE", "manualReview": review,
               "answer": {"status": "REFERENCES", "citations": {"fixture.ref@1": 200}}}
        report = {"corpusType": "DEVELOPMENT", "release": 81, "corpusSha256": "abc", "cases": 1,
                  "queries": [row], "answer": {}}
        with self.assertRaisesRegex(ValueError, "尚未填全"):
            bench.finish_review(report, [case], "abc", "Reviewer")
        outcome["outcome"] = "SATISFIED"
        self.assertEqual(0, bench.finish_review(report, [case], "abc", "Reviewer")["answer"]["completeAnswerRate"])
        row["answer"].update(points=[{"text": "核对同一版本"}], supportedPoints=1)
        self.assertEqual(1, bench.finish_review(report, [case], "abc", "Reviewer")["answer"]["completeAnswerRate"])
        self.assertEqual({"SATISFIED": 1}, report["answer"]["businessCriteria"])
        review["unsupportedClaims"] = True
        self.assertEqual(0, bench.finish_review(report, [case], "abc", "Reviewer")["answer"]["completeAnswerRate"])


if __name__ == "__main__":
    unittest.main()
