"""Select Gradle checks for the exact tree checked out by GitHub Actions."""

import os
import re
import subprocess
import sys
from pathlib import Path


def tasks_for(paths: list[str]) -> list[str]:
    if not paths:
        return ["verifyAll"]

    tasks = set()
    for path in paths:
        if path.endswith((".gradle", ".gradle.kts", "/gradle.properties")):
            return ["verifyAll"]
        if path == "REVIEW.md" or path.startswith("development/"):
            continue
        local = path.removeprefix("relang-docs/")
        if local in {"AGENTS.md", "CLAUDE.md", ".agents/skills"} or local.startswith(".claude/skills/"):
            continue
        if path in {"README.md", "relang-core/README.md"} or path.startswith("relang-docs/"):
            tasks.add("verifyDocs")
        elif path.startswith(("relang-vscode/", "relang-lsp/")):
            tasks.add("verifyVSCode")
        elif path.startswith("relang-intellij/"):
            tasks.add("verifyIntelliJ")
        elif path.startswith("relang-textmate/"):
            tasks.update(("verifyVSCode", "verifyIntelliJ"))
        else:
            # Includes the runtime, native tools, CI itself and new modules.
            return ["verifyAll"]
    return sorted(tasks)


def select(event: str, ref: str, base: str, native: bool = False) -> list[str]:
    if event == "push" and ref.startswith("refs/tags/"):
        return ["verifyRelease"]
    if event == "workflow_dispatch":
        return ["verifyRelease" if native else "verifyAll"]
    if event != "pull_request" and not (event == "push" and ref.startswith("refs/heads/")):
        return ["verifyAll"]
    if not re.fullmatch(r"[0-9a-f]{40}", base) or base == "0" * 40:
        return ["verifyAll"]

    # HEAD is the tested merge on PRs. On pushes, compare the entire batch to its previous tip.
    # Treat moves as deletion + addition so both affected components are tested.
    try:
        diff = subprocess.check_output(
            ["git", "diff", "--no-renames", "--name-only", "-z", base, "HEAD", "--"]
        )
    except subprocess.CalledProcessError:
        print("Cannot compare revisions, running full verification.", file=sys.stderr)
        return ["verifyAll"]
    return tasks_for([os.fsdecode(name) for name in diff.split(b"\0") if name])


if __name__ == "__main__":
    selected = select(
        os.environ["GITHUB_EVENT_NAME"], os.environ["GITHUB_REF"], os.getenv("BASE_SHA", ""),
        native=os.getenv("VERIFY_NATIVE") == "true",
    )
    with Path(os.environ["GITHUB_OUTPUT"]).open("a") as output:
        print("tasks=" + " ".join(selected), file=output)
    with Path(os.environ["GITHUB_STEP_SUMMARY"]).open("a") as summary:
        print("### Verification\n\n- Repository structure and Python tests", file=summary)
        for task in selected:
            print(f"- `{task}`", file=summary)
