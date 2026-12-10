"""验收 ES 向量空间与精确段落的可重复定位。"""

from importlib import import_module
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
