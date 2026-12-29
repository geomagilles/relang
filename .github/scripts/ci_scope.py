"""Select Gradle checks for the exact tree checked out by GitHub Actions."""

import os
import re
import subprocess
import sys
from pathlib import Path


def tasks_for(paths: list[str]) -> list[str]:
    # Ordinary language, tooling and documentation edits are verified locally.
    # Include both sides of renames and default to full checks for new modules.
    for path in paths:
        name = path.rsplit("/", 1)[-1]
        if (path.startswith((".github/workflows/", ".github/scripts/", "gradle/", "buildSrc/",
                             "specs/", "relang-native/", "experiments/native-runtime/src/"))
                or "/META-INF/native-image/" in path
                or name in {"gradlew", "gradlew.bat", "gradle.properties", "Dockerfile", "Makefile",
                            "setup.py", "pyproject.toml", "requirements-build.txt", "_native.py",
                            "package.json", "package-lock.json", "tsconfig.json", ".vscodeignore", "plugin.xml"}
                or name.endswith((".gradle", ".gradle.kts", ".sh", ".bat", ".ps1", ".c", ".h", ".cpp"))):
            return ["verifyAll"]
        if (path in {"AGENTS.md", "CLAUDE.md", "REVIEW.md", "README.md", "SCRIPTING.md",
                     "CONTRIBUTING.md", "LICENSE", ".gitignore"}
                or path.startswith((".agents/", ".claude/", "development/", "assets/", "examples/",
                                    "conformance/", "relang-core/", "relang-compiler/", "relang-runner/",
                                    "relang-lsp/", "relang-vscode/", "relang-intellij/", "relang-textmate/",
                                    "relang-docs/", "relang-python/", "experiments/native-runtime/"))):
            continue
        return ["verifyAll"]
    return [] if paths else ["verifyAll"]


def select(event: str, ref: str, base: str, native: bool = False) -> list[str]:
    if event == "push" and ref.startswith("refs/tags/"):
        return ["verifyRelease"]
    if event == "workflow_dispatch":
        return ["verifyRelease" if native else "verifyAll"]
    try:
        if event == "pull_request":
            # The event base can lag the target used to build the tested merge.
            if not re.fullmatch(r"refs/pull/[0-9]+/merge", ref):
                return ["verifyAll"]
            parents = subprocess.check_output(["git", "show", "-s", "--format=%P", "HEAD"]).split()
            if len(parents) != 2:
                return ["verifyAll"]
            base = "HEAD^1"
        elif event == "push" and ref.startswith("refs/heads/"):
            # Compare the entire push to the previous branch tip.
            if not re.fullmatch(r"[0-9a-f]{40}", base) or base == "0" * 40:
                return ["verifyAll"]
        else:
            return ["verifyAll"]

        # Treat moves as deletion + addition so both affected components are tested.
        diff = subprocess.check_output(
            ["git", "diff", "--no-renames", "--name-only", "-z", base, "HEAD", "--"]
        )
    except subprocess.CalledProcessError:
        print("Cannot compare revisions, running full verification.", file=sys.stderr)
        return ["verifyAll"]
    return tasks_for([os.fsdecode(name) for name in diff.split(b"\0") if name])


if __name__ == "__main__":
    event = os.environ["GITHUB_EVENT_NAME"]
    specification = event == "pull_request" and os.getenv("SPECIFICATION_PR") == "true"
    selected = ["verifyAll"] if specification else select(
        event, os.environ["GITHUB_REF"], os.getenv("BASE_SHA", ""),
        native=os.getenv("VERIFY_NATIVE") == "true",
    )
    with Path(os.environ["GITHUB_OUTPUT"]).open("a") as output:
        if event == "pull_request" and not specification:
            print("check_history=true", file=output)
        print("tasks=" + " ".join(selected), file=output)
    with Path(os.environ["GITHUB_STEP_SUMMARY"]).open("a") as summary:
        print("### Verification\n\n- Repository structure and Python tests", file=summary)
        if specification:
            print("- Specification PR (development history guard exempted)", file=summary)
        for task in selected:
            print(f"- `{task}`", file=summary)
