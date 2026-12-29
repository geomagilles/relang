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

    def test_ordinary_pr_and_push_skip_gradle(self):
        paths = ["REVIEW.md", "README.md", "SCRIPTING.md", "CONTRIBUTING.md", "examples/order.re",
                 "relang-core/src/Test.java", "relang-compiler/src/Test.java", "relang-runner/src/Test.java",
                 "relang-docs/topics/example.md", "relang-lsp/src/Server.java", "relang-intellij/src/Editor.kt",
                 "relang-textmate/syntaxes/example.json", "relang-vscode/src/extension.ts",
                 "relang-python/src/relang/values.py", "conformance/check.py",
                 "experiments/native-runtime/tests/CheckReference.java"]
        self.assertEqual(ci_scope.tasks_for(paths), [])
        with patch("ci_scope.subprocess.check_output", side_effect=[b"one two", b"README.md", b"README.md"]):
            self.assertEqual(ci_scope.select("pull_request", "refs/pull/1/merge", ""), [])
            self.assertEqual(ci_scope.select("push", "refs/heads/specs", "a" * 40), [])

    def test_platform_change_in_mixed_pr_requires_full_verification(self):
        for path in [
            "gradlew", "gradle.properties", "gradle/wrapper/gradle-wrapper.jar", "buildSrc/src/Tasks.kt",
            "relang-native/src/Test.java", "experiments/native-runtime/src/Compile.java", "examples/build.sh",
            "relang-python/setup.py", "relang-python/src/relang/_native.py", "relang-python/requirements-build.txt",
            "relang-vscode/package-lock.json", "relang-vscode/package.json", "relang-intellij/src/main/META-INF/plugin.xml",
            "relang-core/src/main/resources/META-INF/native-image/example/config.json",
            "experiments/native-runtime/build.sh", "specs/v0.1/ReLangV01.g4",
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
            source = root / "relang-native" / "odd\nname"
            source.parent.mkdir()
            source.write_text("test")
            git("add", ".")
            git("commit", "-qm", "Initial state")
            base = git("rev-parse", "HEAD")
            (root / "relang-lsp").mkdir()
            git("mv", "relang-native/odd\nname", "relang-lsp/odd\nname")
            git("commit", "-qm", "Move file between modules")
            base_after_move = git("rev-parse", "HEAD")
            (root / "README.md").write_text("example")
            git("add", ".")
            git("commit", "-qm", "Add documentation")

            output = root / "output"
            def selected(event, ref, previous, specification="false"):
                output.write_text("")
                subprocess.run([sys.executable, ci_scope.__file__], cwd=root, check=True, env={
                    **os.environ, "SPECIFICATION_PR": specification, "GITHUB_EVENT_NAME": event, "GITHUB_REF": ref, "BASE_SHA": previous,
                    "GITHUB_OUTPUT": str(output), "GITHUB_STEP_SUMMARY": str(root / "summary"),
                })
                return output.read_text()

            expected = "tasks=verifyAll\n"
            self.assertEqual(selected("push", "refs/heads/specs", base), expected)
            self.assertEqual(selected("push", "refs/heads/specs", base_after_move), "tasks=\n")
            guard = "check_history=true\n"
            merge_ref = "refs/pull/1/merge"
            self.assertEqual(selected("pull_request", merge_ref, base), guard + expected)

            # The target gained a platform change after the PR branched off.
            topic = git("rev-parse", "HEAD")
            git("checkout", "-q", "--detach", base_after_move)
            (root / "relang-core").mkdir()
            (root / "relang-core/build.gradle").write_text("target only")
            git("add", "relang-core")
            git("commit", "-qm", "Advance target")
            target = git("rev-parse", "HEAD")
            git("merge", "-q", "--no-ff", "-m", "Test merge", topic)
            for stale_base in [base, ""]:
                with self.subTest(stale_base=stale_base):
                    self.assertEqual(selected("pull_request", merge_ref, stale_base), guard + "tasks=\n")

            # Labeling a dedicated specification PR forces full checks even for a
            # documentation-only diff. Removing the label restores the guard.
            self.assertEqual(selected("pull_request", merge_ref, target, "true"), expected)
            self.assertEqual(selected("pull_request", merge_ref, target), guard + "tasks=\n")
            self.assertEqual(selected("push", "refs/tags/v1", "", "true"), "tasks=verifyRelease\n")

            # Reverse the parents so the platform change now belongs to the PR.
            git("checkout", "-q", "--detach", topic)
            git("merge", "-q", "--no-ff", "-m", "Platform PR", target)
            self.assertEqual(selected("pull_request", merge_ref, target), guard + expected)
