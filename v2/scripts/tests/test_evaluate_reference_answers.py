"""独立评估保留精确的证据和权限口径。"""

import hashlib
from http.server import BaseHTTPRequestHandler, HTTPServer
from importlib import import_module
import json
from pathlib import Path
import sys
from tempfile import TemporaryDirectory
from threading import Thread
import unittest


sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
answers = import_module("evaluate-reference-answers")
review = import_module("prepare-independent-review")


def evidence(key):
    return {"reference": {"knowledgeId": key, "version": 1, "sequence": 81},
            "excerpt": "仅批准后才可以撤回。撤回后停止对外披露。"}


class AssistantEvidenceEvaluationTest(unittest.TestCase):
    def test_exact_pinned_answer_and_fourth_readable_reference_keep_distinct_scores(self):
        selected = ["fixture.first", "fixture.second", "fixture.third", "fixture.pinned"]
        calls = []
        answer = {"sequence": 81, "status": "RETRIEVAL_ONLY",
                  "evidence": [evidence(key) for key in selected],
                  "points": [{"reference": evidence(key)["reference"], "text": "核对撤回", "quote": "仅批准后才可以撤回。"}
                             for key in ("fixture.second", "fixture.pinned")]}

        class Fixture(BaseHTTPRequestHandler):
            def log_message(self, *_):
                pass

            def send_json(self, payload, status=200):
                self.send_response(status)
                self.send_header("Content-Type", "application/json")
                self.end_headers()
                self.wfile.write(json.dumps(payload).encode())

            def do_GET(self):
                calls.append((self.path, self.headers.get("Authorization")))
                if self.path.startswith("/api/v2/search/"):
                    self.send_json({"sequence": 81, "references": [{"knowledgeId": "fixture.first", "version": 1}]})
                else:
                    key = self.path.split("/")[-2]
                    self.send_json({**evidence(key), "purpose": "EXPLORATION"}, 403 if key == "fixture.second" else 200)

            def do_POST(self):
                calls.append((self.path, self.headers.get("Authorization")))
                self.rfile.read(int(self.headers["Content-Length"]))
                self.send_json(answer)

        with HTTPServer(("127.0.0.1", 0), Fixture) as server:
            thread = Thread(target=server.serve_forever)
            thread.start()
            try:
                rows = list(answers.evaluated(
                    f"http://127.0.0.1:{server.server_port}", "fixture-token", 81,
                    [("task-1", "核对 fixture.pinned@1", {"fixture.pinned@1", "fixture.second@1"})],
                    include_points=True, independent=True))
            finally:
                server.shutdown()
                thread.join()
        row, = rows
        self.assertEqual(6, len(calls))
        self.assertTrue(all(token == "Bearer fixture-token" for _, token in calls))
        self.assertEqual(1, row["selectedExpected"])
        self.assertEqual(0, row["selectedExpectedAt3"])
        self.assertEqual(403, row["selectedEvidenceReadHttp"]["fixture.second@1"])
        self.assertIn("fixture.pinned@1", row["selectedOutsideKeywordResults"])
        self.assertEqual(["fixture.pinned@1"], row["supportedAnswerPoints"])
        self.assertEqual(["fixture.pinned"], [point["reference"]["knowledgeId"] for point in row["answerPoints"]])

    def test_historical_unchecked_receipt_and_failed_request_cannot_create_review_sheet(self):
        with TemporaryDirectory() as temp:
            paths = [Path(temp) / name for name in ("candidate", "seal", "corpus", "search", "assistant")]

            def write(path, contents):
                raw = json.dumps(contents).encode()
                path.write_bytes(raw)
                return hashlib.sha256(raw).hexdigest()

            candidate, seal, corpus, search, assistant = paths
            digest = "a" * 64
            candidate_sha = write(candidate, {"release": {"sequence": 81}, "commit": "a" * 40, "jars": {"test": digest},
                                             "configurationAndSnapshotSha256": {"test": digest}})
            reference = "fixture.first@1"
            corpus_sha = write(corpus, [{"id": "checked", "category": "fixture", "release": 81, "question": "核对权限",
                                         "evidence": [reference]}])
            write(seal, {"candidateSha256": candidate_sha, "corpusSha256": corpus_sha, "reviewer": "受控测试夹具",
                         "role": "reader", "targetEnvironment": "回环", "runtimeConfigSha256": digest, "indexSha256": digest,
                         "scoringSheetSha256": digest, "modelAuthorization": "local-deterministic",
                         "sealedAt": "2026-01-01T00:00:00Z"})
            result = {"id": "checked", "category": "fixture", "ranks": {reference: 1}, "firstFour": [reference],
                      "evidenceReadHttp": {reference: 200}}
            write(search, {"quality": {"independent": {"corpusSha256": corpus_sha,
                          "evidenceVerification": "EXACT_DETAIL_SAME_READER", "queries": [result]}}})
            row = {"id": "checked", "expected": [reference], "retrieved": [reference], "selected": [reference],
                   "supportedAnswerPoints": [], "status": "RETRIEVAL_ONLY", "answerMillis": 25,
                   "selectedEvidenceReadHttp": {reference: 200}, "selectedOutsideKeywordResults": [],
                   "searchHttp": 200, "answerHttp": 503}
            receipt = {"sequence": 81, "corpusSha256": corpus_sha, "httpErrors": 0, "cases": [row]}
            write(assistant, receipt)
            with self.assertRaisesRegex(ValueError, "精确正文回读"):
                review.prepare(*paths)
            receipt["evidenceVerification"] = "EXACT_DETAIL_SAME_READER"
            write(assistant, receipt)
            with self.assertRaisesRegex(ValueError, "含失败请求"):
                review.prepare(*paths)
            row["answerHttp"] = 200
            write(assistant, receipt)
            report = review.prepare(*paths)
            self.assertEqual("PENDING_INDEPENDENT_REVIEW", report["state"])
            self.assertIsNone(report["cases"][0]["review"]["completeAnswer"])


if __name__ == "__main__":
    unittest.main()
