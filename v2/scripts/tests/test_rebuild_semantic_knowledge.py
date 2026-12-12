"""验收 ES 向量空间与精确段落的可重复定位。"""

from importlib import import_module
from io import StringIO
import json
import stat
from tempfile import TemporaryDirectory
from unittest.mock import Mock, patch
from pathlib import Path
import unittest
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
semantic = import_module("rebuild-semantic-knowledge")


class SemanticIndexTests(unittest.TestCase):
    def setUp(self):
        self.env = {semantic.ENV + "REVISION": "fixture-v1", semantic.ENV + "DIMENSIONS": "3"}
        self.profile, self.dims, self.region = semantic.profile(self.env)
        self.document = {"workspace": "reference", "sequence": 81, "policyEpoch": 7, "knowledgeId": "rule.testing",
                         "version": 1, "inputSha256": "a" * 64, "title": "构拟标题", "indexedText": "构拟正文"}
        self.digest = semantic.digest("构拟标题\n构拟正文")

    def test_same_dimension_does_not_make_models_and_chunk_strategies_compatible(self):
        for name, value in (("MODEL", "text-embedding-3-large"), ("CHUNKING", "title-body-256-v1"),
                            ("REVISION", "fixture-v2"), ("ORIGIN", "https://eu.api.openai.com")):
            with self.subTest(name=name):
                other, dims, _ = semantic.profile(self.env | {semantic.ENV + name: value})
                self.assertEqual(3, dims)
                self.assertNotEqual(self.profile, other)

    def test_exact_content_can_be_reused_across_approved_releases(self):
        approval = {"rule.testing@1#0": self.digest}
        older = semantic.chunks({"ref": self.document}, approval, self.profile, semantic.CHUNKING)
        newer = semantic.chunks({"ref": self.document | {"sequence": 82, "policyEpoch": 8}},
                                approval, self.profile, semantic.CHUNKING)
        key = next(iter(older))
        self.assertEqual({key}, set(newer))
        self.assertEqual(82, newer[key][2]["sequence"])
        self.assertEqual(8, newer[key][2]["policyEpoch"])
        revised = semantic.chunks({"ref": self.document | {"inputSha256": "b" * 64}},
                                  approval, self.profile, semantic.CHUNKING)
        self.assertNotEqual({key}, set(revised))

    def test_changed_or_missing_authority_text_aborts_instead_of_extending_approval(self):
        for loc, content in (("rule.missing@1#0", self.document),
                             ("rule.testing@1#0", self.document | {"indexedText": "新修订的新内容"})):
            with self.subTest(locator=loc), self.assertRaises(ValueError):
                semantic.chunks({"ref": content}, {loc: self.digest}, self.profile, semantic.CHUNKING)

    def test_vector_is_never_accepted_with_invalid_dimension_or_numeric_components(self):
        for invalid in ([1, 0], [1, 0, True], [1, 0, float("inf")], [0, 0, 0]):
            with self.subTest(vector=invalid), self.assertRaises(ValueError):
                semantic.check_vector(invalid, self.dims)

    def test_review_writes_only_selected_chunks_without_key_or_index_access(self):
        text = "构" * 256 + "末尾"
        document = self.document | {"indexedText": text}
        with TemporaryDirectory() as temporary:
            path = Path(temporary) / "review.json"
            argv = ["rebuild-semantic-knowledge", "--authority", "http://127.0.0.1:1", "--namespace", "review",
                    "--sequence", "81", "--expected", "1", "--review-locator", "rule.testing@1#1",
                    "--review-output", str(path)]
            with (patch.object(sys, "argv", argv), patch.dict("os.environ", self.env | {
                    semantic.ENV + "CHUNKING": "title-body-256-v1"}, clear=True),
                  patch.object(semantic.rebuild, "Authority") as authority,
                  patch.object(semantic.rebuild, "source_documents", return_value=(7, "last", {"ref": document})),
                  patch.object(semantic, "Elasticsearch") as elastic):
                authority.return_value.page.return_value = (7, [], 64)
                semantic.main()
                with self.assertRaises(FileExistsError):
                    semantic.main()
                authority.return_value.page.assert_called_with("last", 7)
                elastic.assert_not_called()
            self.assertEqual(0o600, stat.S_IMODE(path.stat().st_mode))
            report = json.loads(path.read_text())
            self.assertEqual(81, report["sequence"])
            self.assertEqual(7, report["policyEpoch"])
            self.assertEqual([{"locator": "rule.testing@1#1", "text": "构拟标题\n末尾",
                               "textSha256": semantic.digest("构拟标题\n末尾"), "inputSha256": "a" * 64}],
                             report["chunks"])

    def test_snapshot_inventory_verifies_exact_cards_and_keeps_text_and_claims_local(self):
        section = semantic.semantic_sections
        card = {"id": "rule.testing", "version": 1, "type": "RULE", "title": "构拟标题",
                "summary": "构拟摘要", "scope": "适用条件", "body": {"decision": "  第一段\n\n第二段  "},
                "owner": "本地编辑", "claims": [{"evidence": [{"source": "src.test"}]}]}
        card_digest = semantic.digest(section.wire(card))
        document = self.document | {"inputSha256": card_digest, "truncated": False}
        documents = {"81~rule.testing~1": document}
        with TemporaryDirectory() as temporary:
            root = Path(temporary)
            snapshot = root / "snapshot.json"
            snapshot.write_text(json.dumps(documents), encoding="utf-8")
            (root / "sources.json").write_text('{"src.test":{"reuse":"PARAPHRASE_LINK_ONLY"}}')
            batch = root / "fixture"
            batch.mkdir()
            (batch / "batch.json").write_text(json.dumps({"cards": [card]}))
            plans = [{"sequence": 1, "batches": ["fixture"], "sources": "sources.json"}]
            (root / "releases.json").write_text(json.dumps(plans))
            snapshot_digest = semantic.canonical_snapshot_digest(documents)
            with self.assertRaises(ValueError):
                semantic.verified_snapshot(snapshot, 1, 82, snapshot_digest)
            with self.assertRaises(ValueError):
                semantic.verified_snapshot(snapshot, 1, 81, "0" * 64)
            self.assertEqual((7, documents), semantic.verified_snapshot(snapshot, 1, 81, snapshot_digest))
            cards = section.exact_cards(root, 1, documents)
            context = {"chunking": section.STRATEGY}
            report = semantic.inventory(documents, context, 20, cards)
            self.assertEqual(4, report["counts"]["pendingChunks"])
            self.assertEqual(0, report["counts"]["approvedChunks"])
            self.assertEqual(1, report["counts"]["cardsWithSourceRestrictions"])
            self.assertEqual(["/summary", "/scope", "/body/decision", "/body/decision"],
                             [row["chunkPath"] for row in report["chunks"]])
            self.assertEqual([2, 7], [row["startOffset"] for row in report["chunks"][2:]])
            self.assertNotIn("构拟摘要", json.dumps(report, ensure_ascii=False))
            self.assertNotIn("本地编辑", json.dumps(report, ensure_ascii=False))
            approved = report["chunks"][3]
            indexed = semantic.chunks(documents, {approved["locator"]: approved["textSha256"]},
                                      self.profile, section.STRATEGY, cards)
            self.assertEqual("构拟标题\n第二段", next(iter(indexed.values()))[1])
            (batch / "batch.json").write_text(json.dumps({"cards": [card | {"summary": "已改版"}]}))
            with self.assertRaises(ValueError):
                section.exact_cards(root, 1, documents)

    def test_native_release_inventory_binds_manifest_authority_and_previous_release(self):
        section = semantic.semantic_sections
        old = {"id": "rule.old", "version": 1, "type": "RULE", "title": "已登记规则",
               "summary": "规则摘要", "scope": "适用条件", "body": {"decision": "原有决定"}, "claims": []}
        new = old | {"id": "rule.new", "title": "原生发行规则", "body": {"decision": "新增决定"},
                     "claims": [{"evidence": [{"source": "src.native"}]}]}
        documents = {key: self.document | {"sequence": 2, "knowledgeId": card["id"],
                                           "inputSha256": semantic.digest(section.wire(card))}
                     for key, card in [("old", old), ("new", new)]}
        manifest = {"schemaVersion": 1, "candidateRelease": 2, "baseRelease": 1,
                    "cards": [{"ref": "rule.new@1", "card": new, "body": new["body"]}],
                    "sources": {"src.native": {"reuse": "PARAPHRASE_LINK_ONLY"}}}
        with TemporaryDirectory() as temporary:
            root = Path(temporary)
            path = root / "frozen.json"
            (root / "releases.json").write_text(json.dumps([{"sequence": 1, "batches": ["fixture"], "sources": "sources.json"}]))
            (root / "sources.json").write_text("{}")
            batch = root / "fixture"
            batch.mkdir()
            (batch / "batch.json").write_text(json.dumps({"cards": [old]}))
            raw = section.wire(manifest)
            sha = semantic.digest(raw)
            path.write_text(raw)
            cards = section.exact_cards(root, 2, documents, [f"{sha}={path}"])
            self.assertEqual(f"native:2:{sha}#/cards/0/card", cards[("rule.new", 1)][1])
            inventory = semantic.inventory(documents, {"chunking": section.STRATEGY}, None, cards)
            self.assertEqual(2, inventory["counts"]["pendingCards"])
            self.assertEqual(0, inventory["counts"]["approvedCards"])
            self.assertIsNone(inventory["documentEstimate"]["nanoUsdUpperBound"])
            self.assertEqual([{"id": "src.native", "reuse": "PARAPHRASE_LINK_ONLY"}], cards[("rule.new", 1)][2])

            with self.assertRaisesRegex(ValueError, "摘要与冻结回执"):
                section.exact_cards(root, 2, documents, [f"{'b' * 64}={path}"])
            with self.assertRaisesRegex(ValueError, "输入摘要"):
                section.exact_cards(root, 2, documents | {"new": documents["new"] | {"inputSha256": "c" * 64}},
                                    [f"{sha}={path}"])
            wrong = section.wire(manifest | {"baseRelease": 0})
            path.write_text(wrong)
            with self.assertRaisesRegex(ValueError, "不属于连续冻结发行"):
                section.exact_cards(root, 2, documents, [f"{semantic.digest(wrong)}={path}"])

    def test_durable_journal_requires_confirmation_for_one_bounded_resend(self):
        with TemporaryDirectory() as temporary:
            root = Path(temporary)
            args = (root, "index", "a" * 64, "grant", "ledger-fingerprint")
            with semantic.BuildJournal(*args, 0, resume=False, retry=False) as created:
                created.before_dispatch("rule.testing@1#0")
                with self.assertRaises(BlockingIOError):
                    with semantic.BuildJournal(*args, 0, resume=True, retry=True):
                        self.fail("并行续传不得共享候选")
            with semantic.BuildJournal(*args, 1, resume=True, retry=False) as held:
                with self.assertRaises(ValueError):
                    held.before_dispatch("rule.testing@1#0")
            with semantic.BuildJournal(*args, 1, resume=True, retry=True) as repaired:
                repaired.before_dispatch("rule.testing@1#0")
                repaired.record_usage("rule.testing@1#0", 2, 11)
            with semantic.BuildJournal(*args, 2, resume=True, retry=True) as exhausted:
                self.assertEqual({"dispatchAttempts": 2, "usageReceipts": 1, "inputTokens": 11,
                                  "unconfirmedAttempts": 1}, exhausted.summary())
                with self.assertRaises(ValueError):
                    exhausted.before_dispatch("rule.testing@1#0")

    def test_resume_rejects_new_grant_replaced_ledger_and_erased_reservations(self):
        with TemporaryDirectory() as temporary:
            root = Path(temporary)
            account = root / "grant.ledger"
            account.write_bytes(b"\0" * 16)
            binding, reservations = semantic.ledger_binding(root, "grant")
            args = (root, "index", "a" * 64)
            with semantic.BuildJournal(*args, "grant", binding, reservations, resume=False, retry=False) as journal:
                journal.before_dispatch("rule.testing@1#0")
                # 该尝试没有供应商用量回执。已预占的未知费用仍需防止被同一 inode 截短。
                with account.open("ab") as stream:
                    stream.write(b"\0" * 16)
            account.write_bytes(b"\0" * 16)
            self.assertEqual((binding, reservations), semantic.ledger_binding(root, "grant"))
            for grant_id, bound_ledger, entries in (("another-grant", binding, 2), ("grant", binding, reservations)):
                with self.subTest(grant_id=grant_id, entries=entries), self.assertRaises(ValueError):
                    with semantic.BuildJournal(*args, grant_id, bound_ledger, entries, resume=True, retry=True):
                        self.fail("改变批准或清空预占会影响原费用额度")
            account.rename(root / "previous.ledger")
            other_binding, reservations = semantic.ledger_binding(root, "grant", create=True)
            self.assertNotEqual(binding, other_binding)
            with self.assertRaises(ValueError):
                with semantic.BuildJournal(*args, "grant", other_binding, reservations, resume=True, retry=True):
                    self.fail("替换费用账本后不得恢复原向量候选")

    def test_revocation_during_throttling_stops_second_fragment_of_the_same_page(self):
        document = self.document | {"indexedText": "构" * 480 + "撤权后不得派发"}
        documents = {"ref": document}
        planned = {locator: semantic.digest(text)
                   for locator, _, text, _, _ in semantic.iter_chunks(documents, None, semantic.CHUNKING)}
        records = semantic.chunks(documents, planned, self.profile, semantic.CHUNKING)
        authority = Mock(sequence=81)
        authority.page.side_effect = [(7, [document], 100), (8, [document], 100)]
        verify_document = semantic.exact_dispatch_check(authority, documents, 7)
        checks = Mock()
        by_locator = {locator: metadata for locator, _, metadata in records.values()}

        def verify_dispatch(locator):
            verify_document(by_locator[locator])
            checks()
            return 0

        process = Mock(stdin=StringIO(), stdout=StringIO(json.dumps({
            "profileSha256": self.profile, "vector": [1, 0, 0], "inputTokens": 3
        }) + "\n"))
        approval_sha = "c" * 64
        embed = semantic.Embedder(Path("fixture.jar"), self.profile, self.dims, 60, verify_dispatch, approval_sha)
        with (TemporaryDirectory() as temporary, patch.object(semantic.subprocess, "Popen", return_value=process),
              patch.object(semantic, "sleep") as pace, patch.object(semantic, "store_vector") as store,
              patch.dict("os.environ", {semantic.ENV + "BUILD_ENABLED": "true"})):
            with semantic.BuildJournal(Path(temporary), "index", "a" * 64, "grant", "ledger", 0,
                                       resume=False, retry=False) as journal:
                embed.journal = journal
                with self.assertRaisesRegex(ValueError, "策略修订已变化"):
                    semantic.install(Mock(), "index", records, self.profile, self.dims, semantic.CHUNKING,
                                     None, lambda: None, embed, journal=journal)
                self.assertEqual({"rule.testing@1#0": 1}, dict(journal.attempts))
                self.assertEqual("rule.testing@1#1", journal.pending)
            pace.assert_called_once()
            store.assert_called_once()
            checks.assert_called_once()
            self.assertEqual(2, authority.page.call_count)
            payloads = [json.loads(line) for line in process.stdin.getvalue().splitlines()]
            self.assertEqual(["rule.testing@1#0"], [row["locator"] for row in payloads])
            self.assertEqual(approval_sha, payloads[0]["approvalSha256"])
            self.assertEqual(0, payloads[0]["minimumReservations"])
