"""Exercise CI scope selection, including real Git paths and multi-commit pushes."""

import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import ci_scope


class ScopeTest(unittest.TestCase):
    def test_structure_only(self):
        self.assertEqual(ci_scope.tasks_for([
            "AGENTS.md", "CLAUDE.md", ".agents/skills", ".claude/skills/cloud/SKILL.md",
            "relang-docs/.claude/skills/doc-writer/SKILL.md", "relang-docs/AGENTS.md",
            "development/versions/001-example/plan.md",
        ]), [])

    def test_review_instructions(self):
        self.assertEqual(ci_scope.tasks_for(["REVIEW.md"]), [])
        self.assertEqual(ci_scope.tasks_for(["REVIEW.md", "relang-core/src/Test.java"]), ["verifyAll"])
        self.assertEqual(ci_scope.tasks_for(["relang-docs/REVIEW.md"]), ["verifyDocs"])

    def test_targeted_checks(self):
        cases = {
            "README.md": ["verifyDocs"],
            "SCRIPTING.md": ["verifyDocs"],
            "CONTRIBUTING.md": ["verifyDocs"],
            "LICENSE": ["verifyDocs"],
            "examples/README.md": ["verifyDocs"],
            "examples/order.re": ["verifyDocs"],
            "examples/orders.relang": ["verifyDocs"],
            "assets/relang.png": ["verifyDocs"],
            "assets/resume.gif": ["verifyDocs"],
            "examples/build.sh": ["verifyAll"],
            "examples/nested/order.re": ["verifyAll"],
            "relang-core/README.md": ["verifyDocs"],
            "relang-docs/topics/example.md": ["verifyDocs"],
            "relang-vscode/package-lock.json": ["verifyVSCode"],
            "relang-lsp/src/Server.java": ["verifyVSCode"],
            "relang-intellij/src/Editor.kt": ["verifyIntelliJ"],
            "relang-textmate/syntaxes/example.json": ["verifyIntelliJ", "verifyVSCode"],
        }
        for path, tasks in cases.items():
            with self.subTest(path=path):
                self.assertEqual(ci_scope.tasks_for([path]), tasks)

    def test_combine_once(self):
        self.assertEqual(ci_scope.tasks_for([
            "AGENTS.md", "relang-intellij/src/Test.kt", "relang-lsp/src/Test.java",
            "relang-textmate/package.json", "README.md",
        ]), ["verifyDocs", "verifyIntelliJ", "verifyVSCode"])

    def test_full_overrides_targets(self):
        for path in [
            "relang-core/src/Test.java", "relang-runner/src/Test.java", "relang-compiler/src/Test.java", "relang-native/src/Test.java",
            "experiments/native-runtime/build.sh", "conformance/check.py", "specs/v0.1/ReLangV01.g4",
            "gradle/verification.gradle", "relang-docs/build.gradle", "relang-lsp/build.gradle.kts",
            ".github/workflows/ci.yml", ".github/scripts/ci_scope.py", "unknown",
        ]:
            with self.subTest(path=path):
                self.assertEqual(ci_scope.tasks_for(["README.md", path, "AGENTS.md"]), ["verifyAll"])
        self.assertEqual(ci_scope.tasks_for([]), ["verifyAll"])

    @patch("ci_scope.subprocess.check_output", return_value=b"AGENTS.md\0")
    def test_manual_tags_and_missing_base(self, diff):
        for event, ref, base in [
            ("workflow_dispatch", "refs/heads/topic", "a" * 40),
            ("push", "refs/heads/specs", "0" * 40),
            ("push", "refs/heads/specs", ""),
            ("pull_request", "refs/pull/1/head", "a" * 40),
        ]:
            with self.subTest(event=event, ref=ref):
                self.assertEqual(ci_scope.select(event, ref, base), ["verifyAll"])
        diff.assert_not_called()

    @patch("ci_scope.subprocess.check_output")
    def test_native_requested_or_release_tag(self, diff):
        self.assertEqual(ci_scope.select("workflow_dispatch", "refs/heads/topic", "", native=True), ["verifyRelease"])
        self.assertEqual(ci_scope.select("push", "refs/tags/v0.1", ""), ["verifyRelease"])
        diff.assert_not_called()

    @patch("ci_scope.subprocess.check_output", side_effect=subprocess.CalledProcessError(128, "git"))
    @patch("sys.stderr")
    def test_unavailable_history(self, stderr, _diff):
        self.assertEqual(ci_scope.select("push", "refs/heads/specs", "a" * 40), ["verifyAll"])
        stderr.write.assert_any_call("Cannot compare revisions, running full verification.")

    def test_git_range_includes_both_sides_of_moves_and_all_commits(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)

            def git(*args):
                return subprocess.check_output(
                    ["git", "-c", "user.name=Fixture", "-c", "user.email=test@example.org",
                     "-c", "commit.gpgSign=false", *args], cwd=root, text=True
                ).strip()

            git("init", "-q")
            source = root / "relang-intellij" / "odd\nname"
            source.parent.mkdir()
            source.write_text("test")
            git("add", ".")
            git("commit", "-qm", "Initial state")
            base = git("rev-parse", "HEAD")
            (root / "relang-lsp").mkdir()
            git("mv", "relang-intellij/odd\nname", "relang-lsp/odd\nname")
            git("commit", "-qm", "Move file between modules")
            (root / "README.md").write_text("example")
            git("add", ".")
            git("commit", "-qm", "Add documentation")

            output = root / "output"
            def selected(event, ref, previous):
                output.write_text("")
                subprocess.run([sys.executable, ci_scope.__file__], cwd=root, check=True, env={
                    **os.environ, "GITHUB_EVENT_NAME": event, "GITHUB_REF": ref, "BASE_SHA": previous,
                    "GITHUB_OUTPUT": str(output), "GITHUB_STEP_SUMMARY": str(root / "summary"),
                })
                return output.read_text()

            expected = "tasks=verifyDocs verifyIntelliJ verifyVSCode\n"
            self.assertEqual(selected("push", "refs/heads/specs", base), expected)
            merge_ref = "refs/pull/1/merge"
            self.assertEqual(selected("pull_request", merge_ref, base), "tasks=verifyAll\n")

            # The target gained a runtime change after the PR branched off.
            topic = git("rev-parse", "HEAD")
            git("checkout", "-q", "--detach", base)
            (root / "relang-core").mkdir()
            (root / "relang-core/runtime.java").write_text("target only")
            git("add", "relang-core")
            git("commit", "-qm", "Advance target")
            target = git("rev-parse", "HEAD")
            git("merge", "-q", "--no-ff", "-m", "Test merge", topic)
            for stale_base in [base, ""]:
                with self.subTest(stale_base=stale_base):
                    self.assertEqual(selected("pull_request", merge_ref, stale_base), expected)

            # Reverse the parents so the runtime change now belongs to the PR.
            git("checkout", "-q", "--detach", topic)
            git("merge", "-q", "--no-ff", "-m", "Runtime PR", target)
            self.assertEqual(selected("pull_request", merge_ref, target), "tasks=verifyAll\n")
