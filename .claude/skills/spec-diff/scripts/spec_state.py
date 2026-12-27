"""Fingerprint committed, staged and local specification content without writing it."""

import argparse
import hashlib
import os
from pathlib import Path
import stat
import subprocess


def fingerprint(root: Path) -> str:
    specs = root / "specs"
    if specs.is_symlink() or not specs.is_dir():
        raise SystemExit("Expected a real specs directory at the repository root")
    def git(*args: str) -> bytes:
        return subprocess.check_output(["git", *args, "--", "specs/"], cwd=root)

    # A commit can move HEAD without changing the index or the working files.
    digest = hashlib.sha256(git("ls-tree", "-z", "HEAD"))
    digest.update(git("ls-files", "--stage", "-z"))
    paths = git("ls-files", "--cached", "--others", "--exclude-standard", "-z")
    for name in sorted(set(paths.split(b"\0")) - {b""}):
        digest.update(name + b"\0")
        path = root / os.fsdecode(name)
        try:
            info = path.lstat()
        except (FileNotFoundError, NotADirectoryError):
            digest.update(b"missing\0")
            continue
        digest.update(f"{info.st_mode}:".encode())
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
    current = fingerprint(Path(__file__).resolve().parents[4])
    print(current)
    if expected is not None and current != expected:
        raise SystemExit("Specification state changed. Inspect concurrent edits without restoring files.")
