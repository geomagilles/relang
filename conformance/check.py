"""Run the same cases against the JVM launcher or the native interpreter."""

import argparse
import json
from pathlib import Path
import re
import subprocess
import tempfile


def valid(expected):
    if not isinstance(expected, dict):
        return False
    if expected.keys() == {"result", "suspensions"}:
        count = expected["suspensions"]
        return isinstance(expected["result"], str) and type(count) is int and count >= 0
    code = expected.get("diagnostic")
    if not isinstance(code, str):
        return False
    if expected.keys() in ({"diagnostic", "at"}, {"diagnostic", "at", "width"}):
        at = expected["at"]
        width = expected.get("width", 1)
        return (bool(re.fullmatch("RL[12][0-9]{3}", code)) and isinstance(at, str)
                and type(width) is int and width > 0
                and bool(re.fullmatch("[1-9][0-9]*:[1-9][0-9]*", at)))
    return len(expected) == 1 and bool(re.fullmatch("RL3[0-9]{3}", code))


def cases(root):
    for directory in sorted(root.glob("*/*")):
        if not directory.is_dir() or directory.parent.name == "events":
            continue
        source = directory / "program.re"
        if not source.is_file():
            raise ValueError(f"{directory}: missing program.re")
        expected = json.loads((directory / "expected.json").read_text(encoding="utf-8"))
        if not valid(expected):
            raise ValueError(f"{directory}: invalid expectation {expected!r}")
        yield source, expected


def matches_diagnostic(stderr, source, expected):
    code = expected["diagnostic"]
    if "at" not in expected:
        return f"[{code}]" in stderr
    at = expected["at"]
    lines = stderr.splitlines()
    for i, header in enumerate(lines):
        if not header.startswith(f"error[{code}]: ") or i + 1 >= len(lines):
            continue
        if lines[i + 1] != f" --> {source.name}:{at}":
            continue
        if "width" not in expected:
            return True
        column = int(at.split(":")[1])
        pointer = "  | " + " " * (column - 1) + "^" * expected["width"]
        if i + 4 < len(lines) and lines[i + 4] == pointer:
            return True
    return False


def run(binary, source, expected, state):
    pauses = expected.get("suspensions", 0)
    for step in range(pauses + 1):
        command = [binary, source]
        if pauses:
            command.extend(["--state-format", "protobuf", "--state-out", state])
        if step:
            command.extend(["--state-in", state])
        proc = subprocess.run(command, capture_output=True, text=True, timeout=30)
        if step < pauses:
            ok = proc.returncode == 75 and state.is_file() and state.stat().st_size > 0
        elif "diagnostic" in expected:
            ok = proc.returncode == 1 and matches_diagnostic(proc.stderr, source, expected)
        else:
            ok = proc.returncode == 0 and proc.stdout.splitlines() == [f"Result: {expected['result']}"]
        if not ok:
            raise ValueError(f"step {step}, expected {expected}, got {proc.returncode}\n{proc.stdout}{proc.stderr}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("binary", type=Path)
    binary = parser.parse_args().binary.resolve()
    root = Path(__file__).resolve().parent
    suite = list(cases(root))
    if not suite:
        raise SystemExit("No conformance cases discovered")
    failures = 0
    for source, expected in suite:
        name = source.parent.relative_to(root)
        try:
            with tempfile.TemporaryDirectory() as work:
                run(binary, source, expected, Path(work) / "state.pb")
            print(f"PASS {name}")
        except (ValueError, subprocess.TimeoutExpired) as error:
            failures += 1
            print(f"FAIL {name}: {error}")
    print(f"{binary.name}: {len(suite)} cases, {failures} failures")
    if failures:
        raise SystemExit(1)


if __name__ == "__main__":
    main()
