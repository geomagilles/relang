"""Regression cases for the Markdown checks. Run with unittest discovery."""

import tempfile
import unittest
from pathlib import Path

from check import check


class SkillLinksTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        self.folder = self.root / ".claude/skills/example"
        (self.folder / "references").mkdir(parents=True)
        (self.root / ".agents").mkdir()
        (self.root / ".agents/skills").symlink_to("../.claude/skills", target_is_directory=True)
        (self.folder / "SKILL.md").write_text(
            "---\nname: example\ndescription: Check links\n---\n[Guide](references/guide.md)\n"
        )
        self.guide = self.folder / "references/guide.md"

    def test_supporting_files_resolve_relative_to_their_own_directory(self):
        self.guide.write_text('[Back](../SKILL.md "home")\n[Mail](mailto:a@b.c)\n'
                              '`[code](missing.md)`\n```md\n[x](missing.md)\n```\n')
        self.assertEqual(check(self.root, None), [])

    def test_missing_destinations(self):
        for text in ('[x](missing.md "title")', '[x][r]\n\n[r]: missing.md'):
            with self.subTest(text=text):
                self.guide.write_text(text)
                self.assertEqual(check(self.root, "example"), [f"{self.guide} broken link missing.md"])

    def test_unclosed_fence_in_supporting_file(self):
        self.guide.write_text("````markdown\n```relang\n```\n")
        self.assertEqual(check(self.root, None), [f"{self.guide} unclosed code fence"])
