import io
from pathlib import Path
import runpy
import unittest


SCRIPT = Path(__file__).resolve().parents[1] / "rehearse-linux-data.py"
DATA = runpy.run_path(SCRIPT)
DDL = b"CREATE TABLE `project` (\n  `id` int PRIMARY KEY\n) ENGINE=InnoDB;\n"


class FixtureDatabase:
    def columns(self, schema, table):
        if schema == "candidate":
            return {"id": "PRI", "label": "", "candidate_extra": ""}
        return {"id": "PRI", "label": ""}

    def sql(self, statement):
        self.statement = statement
        return ["0", "2", "1"]


class DataRehearsalTest(unittest.TestCase):
    def test_dump_digest_ignores_row_order_but_retains_content_and_duplicates(self):
        row = lambda value: b"INSERT INTO `project` VALUES (" + value + b");\n"
        digest = DATA["dump_digest"]
        first = digest(io.BytesIO(DDL + row(b"1") + row(b"2")))
        self.assertEqual(first, digest(io.BytesIO(DDL + row(b"2") + row(b"1"))))
        self.assertNotEqual(first, digest(io.BytesIO(DDL + row(b"1") + row(b"1"))))
        self.assertNotEqual(first, digest(io.BytesIO(DDL + row(b"1"))))

    def test_dump_digest_normalizes_only_charset_implied_by_the_same_collation(self):
        compact = b"  `label` varchar(20) COLLATE utf8mb4_0900_as_cs DEFAULT NULL,\n"
        expanded = compact.replace(b"COLLATE", b"CHARACTER SET utf8mb4 COLLATE")
        source = DDL.replace(b"  `id`", compact + b"  `id`")
        restored = source.replace(compact, expanded)
        digest = DATA["dump_digest"]
        self.assertEqual(digest(io.BytesIO(source)), digest(io.BytesIO(restored)))
        self.assertNotEqual(digest(io.BytesIO(source)),
                            digest(io.BytesIO(restored.replace(b"0900_as_cs", b"0900_ai_ci"))))

    def test_restore_schema_treats_only_nullable_integer_null_default_as_equivalent(self):
        implicit = b"  `flag` tinyint,\n"
        source = DDL.replace(b"  `id`", implicit + b"  `id`")
        restored = source.replace(implicit, b"  `flag` tinyint DEFAULT NULL,\n")
        digest = DATA["dump_digest"]
        self.assertNotEqual(digest(io.BytesIO(source)), digest(io.BytesIO(restored)))
        verified = digest(io.BytesIO(source), normalize_integer_null=True)
        self.assertEqual(verified, digest(io.BytesIO(restored), normalize_integer_null=True))
        self.assertNotEqual(verified, digest(io.BytesIO(restored.replace(b"DEFAULT NULL", b"DEFAULT 0")),
                                             normalize_integer_null=True))

    def test_rejects_unregistered_names_and_undeclared_dump_tables(self):
        with self.assertRaises(ValueError):
            DATA["ident"]("x`; DROP TABLE project;")
        with self.assertRaises(ValueError):
            DATA["dump_digest"](io.BytesIO(DDL + b"INSERT INTO `undeclared` VALUES (3);\n"))
        with self.assertRaisesRegex(ValueError, "命名空间"):
            DATA["Mysql"]("bizatlas-v1")

    def test_delta_only_touches_compatible_columns_inside_verified_transaction(self):
        database = FixtureDatabase()
        old, after, writes = DATA["change_set"](database, "source", "cutoff", "candidate", "project", "forward")
        self.assertIn("`source`.`project`", old)
        self.assertIn("`cutoff`.`project`", after[0])
        self.assertIn("BINARY l.`label`", after[0])
        self.assertFalse(any("candidate_extra" in statement for statement in writes))
        self.assertEqual({"affectedRows": 3, "verifiedTables": 1},
                         DATA["apply_changes"](database, [(old, after, writes)]))
        self.assertLess(database.statement.index("START TRANSACTION"), database.statement.index("DELETE t"))
        self.assertLess(database.statement.rindex("INSERT INTO change_guard"), database.statement.index("COMMIT"))

    def test_rollback_reports_unsupported_answer_before_commit(self):
        _, after, _ = DATA["change_set"](FixtureDatabase(), "source", "candidate", "rollback", "assistant_turn", "reverse")
        self.assertIn("answer_format <> 'V1'", after[1])


if __name__ == "__main__":
    unittest.main()
