"""Exercise the documented guide validator in a disposable directory."""

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path


CHECKER = Path(__file__).resolve().parents[2] / "docs/scripts/check_guide.py"


class GuideValidationTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)

    def validate(self):
        before = {p: p.read_bytes() for p in self.root.rglob("*") if p.is_file()}
        result = subprocess.run(
            [sys.executable, "-B", str(CHECKER), str(self.root)],
            capture_output=True, text=True,
        )
        self.assertEqual(before, {p: p.read_bytes() for p in self.root.rglob("*") if p.is_file()})
        return result

    def test_missing_index(self):
        result = self.validate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Missing guide directory or README.md", result.stderr)

    def test_boundaries(self):
        (self.root / "README.md").touch()
        for name, limit in [("README.md", 100), ("nested/topic.md", 200)]:
            with self.subTest(name=name):
                path = self.root / name
                path.parent.mkdir(exist_ok=True)
                path.write_text("line\n" * limit)
                self.assertEqual(self.validate().returncode, 0)
                path.write_text("line\n" * (limit + 1))
                result = self.validate()
                self.assertEqual(result.returncode, 1)
                self.assertIn(str(path), result.stderr)
                path.write_text("line\n" * limit)
