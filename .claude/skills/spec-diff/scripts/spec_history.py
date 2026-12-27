"""Check every PR commit and the aggregate diff without touching the checkout."""

import argparse
from pathlib import Path
import subprocess


def check_history(root: Path, base: str) -> None:
    def git(*args: str) -> str:
        return subprocess.check_output(["git", *args], cwd=root, text=True).strip()

    def check_diff(before: str, after: str) -> None:
        changed = git("diff", "--no-ext-diff", "--no-textconv", "--name-only",
                      before, after, "--", "specs/")
        if changed:
            raise ValueError(f"Specification changes between {before} and {after}\n{changed}")

    target = git("rev-parse", "--verify", "--end-of-options", f"{base}^{{commit}}")
    head = git("rev-parse", "--verify", "HEAD")

    def shared_base(commit: str) -> str:
        bases = git("merge-base", "--all", target, commit).splitlines()
        if len(bases) != 1:
            raise ValueError(f"Ambiguous merge base for {commit}")
        return bases[0]

    for row in git("rev-list", "--parents", f"{target}..{head}").splitlines():
        commit, *parents = row.split()
        if not parents:
            raise ValueError(f"Missing parent for {commit}")
        # A merge may inherit canonical changes. Trust only the target history
        # already incorporated at that merge, never an arbitrary second parent.
        check_diff(parents[0] if len(parents) == 1 else shared_base(commit), commit)
    check_diff(shared_base(head), head)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("base", help="Fetched target branch or commit")
    try:
        check_history(Path(__file__).resolve().parents[4], parser.parse_args().base)
    except (ValueError, subprocess.CalledProcessError) as error:
        raise SystemExit(str(error)) from None
    print("Specification history and PR range passed")
