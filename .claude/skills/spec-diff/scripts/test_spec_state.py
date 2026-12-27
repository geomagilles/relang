"""Exercise the protection check in disposable repositories."""

import os
from pathlib import Path
import subprocess
import tempfile
import unittest

from spec_state import fingerprint


class SpecificationStateTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        self.git("init", "-q")
        self.git("config", "user.name", "Fixture")
        self.git("config", "user.email", "fixture@example.invalid")
        self.git("config", "commit.gpgSign", "false")
        self.spec = self.root / "specs" / "draft.md"
        self.spec.parent.mkdir()
        self.spec.write_text("original")
        (self.root / ".gitignore").write_text(".DS_Store\n")
        self.git("add", ".")
        self.git("commit", "-qm", "Initial state")
        self.initial = fingerprint(self.root)

    def git(self, *args):
        return subprocess.check_output(["git", *args], cwd=self.root)

    def test_ignored_files_and_timestamp_changes_are_noise(self):
        (self.spec.parent / ".DS_Store").write_text("noise")
        os.utime(self.spec, (1000, 1000))
        self.assertEqual(self.initial, fingerprint(self.root))

    def test_local_changes_and_index_only_change(self):
        self.spec.write_text("draft")
        local = fingerprint(self.root)
        self.assertNotEqual(local, self.initial)
        self.git("add", "specs")
        self.assertNotEqual(local, fingerprint(self.root))
        self.spec.write_text("original")
        self.assertNotEqual(self.initial, fingerprint(self.root))

    def test_untracked_mode_symlink_and_deletion(self):
        extra = self.spec.parent / "new file.md"
        extra.write_text("new")
        self.assertNotEqual(self.initial, fingerprint(self.root))
        extra.unlink()
        self.spec.chmod(0o755)
        self.assertNotEqual(self.initial, fingerprint(self.root))
        self.spec.unlink()
        missing = fingerprint(self.root)
        self.assertNotEqual(self.initial, missing)
        self.spec.symlink_to("missing.md")
        self.assertNotEqual(missing, fingerprint(self.root))

    def test_scoped_commit_preserves_staged_draft_and_plain_commit_leaks_it(self):
        self.spec.write_text("draft")
        (self.root / "README.md").write_text("implementation")
        self.git("add", ".")
        staged = fingerprint(self.root)
        self.git("commit", "--only", "-qm", "Scoped", "--", "README.md")
        self.assertEqual(staged, fingerprint(self.root))
        self.assertEqual(self.git("diff", "--name-only", "HEAD^", "HEAD", "--", "specs/"), b"")
        self.git("commit", "-qm", "Accidental inclusion")
        self.assertNotEqual(staged, fingerprint(self.root))
        self.assertEqual(self.git("diff", "--name-only", "HEAD^", "HEAD", "--", "specs/"),
                         b"specs/draft.md\n")
