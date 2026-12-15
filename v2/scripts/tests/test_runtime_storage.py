import hashlib
import json
from pathlib import Path
import runpy
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

TOOLS = Path(__file__).resolve().parents[1]
STORE = runpy.run_path(str(TOOLS / "runtime_storage.py"))
ACCEPT = runpy.run_path(str(TOOLS.parent / "runtime/linux-acceptance.py"))
PATHS = [ACCEPT["artifact"](m) for m in ACCEPT["BUILD"]["SERVICES"]]


class RuntimeStorageTest(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name).resolve()
        self.home = self.root / "bizatlas-v2" / "tests"

    def candidate(self, name, formal=False):
        directory = self.home / ("candidate-" + name)
        jars = {}
        for path in PATHS:
            jar = directory / path
            jar.parent.mkdir(parents=True)
            jar.write_bytes(b"frozen")
            jars[path] = hashlib.sha256(b"frozen").hexdigest()
        config = {"v2/runtime/compose.formal.yaml": "hash"} if formal else {}
        (directory / "candidate.json").write_text(json.dumps({"jars": jars, "configurationAndSnapshotSha256": config}))
        return directory

    def complete(self, name, formal=False):
        directory = self.candidate(name, formal)
        STORE["completed"](directory, PATHS, self.root)
        return directory

    def test_share_frozen_only(self):
        src, a, b, c = [self.root / n for n in "sabc"]
        src.write_bytes(b"frozen")
        STORE["freeze_jar"](src, a, False)
        src.write_bytes(b"changed")
        STORE["freeze_jar"](a, b, True)
        self.assertTrue(a.samefile(b))
        self.assertEqual(b.read_bytes(), b"frozen")
        self.assertEqual(b.stat().st_mode & 0o777, 0o400)
        with patch("os.link", side_effect=OSError):
            STORE["freeze_jar"](a, c, True)
        self.assertFalse(a.samefile(c))
        self.assertEqual(a.read_bytes(), c.read_bytes())
        with self.assertRaises(FileExistsError):
            STORE["freeze_jar"](a, b, True)

    def test_only_two_completed_local_bundles_retained(self):
        formal = self.complete("formal", True)
        pending = self.candidate("pending")
        old = self.complete("old")
        (old / "log").touch()
        recent, latest = self.complete("recent"), self.complete("latest")
        for name in PATHS:
            self.assertFalse((old / name).exists())
            for directory in (formal, pending, recent, latest):
                self.assertTrue((directory / name).exists())
        self.assertTrue((old / "log").exists())
        self.assertTrue((old / "candidate.json").exists())

    def test_readers_pins_changes_and_symlinks(self):
        a = self.complete("a")
        b = self.complete("b")
        (b / ".keep").touch()
        with STORE["lease"](a):
            c = self.complete("c")
            (c / PATHS[-1]).write_bytes(b"modified")
            d = self.complete("d")
            (d / PATHS[-1]).unlink()
            (d / PATHS[-1]).symlink_to(b / PATHS[-1])
            self.complete("e")
            self.complete("f")
            for item in (a, b, c, d):
                self.assertTrue((item / PATHS[0]).exists())
        self.complete("g")
        self.assertFalse((a / PATHS[0]).exists())
        self.assertTrue((b / PATHS[-1]).is_file())

    def test_failed_image_build_does_not_register(self):
        window = ACCEPT["Window"].__new__(ACCEPT["Window"])
        window.args = type("Args", (), {"candidate_dir": self.candidate("failure"), "rocketmq_dist": True})
        window.local = True
        with patch.object(window, "_build_images", side_effect=ValueError), self.assertRaises(ValueError):
            window.images()
        self.assertFalse((window.args.candidate_dir / STORE["MARK"]).exists())

    def test_capacity(self):
        with patch("sys.stderr") as err:
            self.candidate("one")
            self.assertGreater(STORE["capacity"](self.root, 0), 0)
            self.assertTrue(err.write.called)
