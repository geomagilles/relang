"""Fingerprint the specs worktree and index without changing either."""

import argparse
import hashlib
import os
from pathlib import Path
import stat
import subprocess


def fingerprint() -> str:
    root = Path(__file__).resolve().parents[4]
    specs = root / "specs"
    if specs.is_symlink() or not specs.is_dir():
        raise SystemExit("Expected a real specs directory at the repository root")
    index = subprocess.check_output(
        ["git", "ls-files", "--stage", "-z", "--", "specs/"], cwd=root
    )
    digest = hashlib.sha256(index)
    for path in [specs, *sorted(specs.rglob("*"))]:
        info = path.lstat()
        digest.update(os.fsencode(path.relative_to(root)) + b"\0")
        digest.update(f"{info.st_mode}:{info.st_mtime_ns}:".encode())
        if stat.S_ISLNK(info.st_mode):
            digest.update(os.fsencode(os.readlink(path)) + b"\0")
        elif stat.S_ISREG(info.st_mode):
            digest.update(hashlib.sha256(path.read_bytes()).digest())
        elif not stat.S_ISDIR(info.st_mode):
            raise SystemExit(f"Unexpected file type in {path}")
    return digest.hexdigest()


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--expect", help="Fail if the current fingerprint differs from this value")
    expected = parser.parse_args().expect
    current = fingerprint()
    print(current)
    if expected is not None and current != expected:
        raise SystemExit("Specification state changed. Inspect concurrent edits without restoring files.")
