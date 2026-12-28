"""Run the same cases against the JVM launcher or the native interpreter."""

import argparse
import json
from pathlib import Path
import re
import subprocess
import tempfile


def location(value):
    return isinstance(value, str) and bool(re.fullmatch("[1-9][0-9]*:[1-9][0-9]*", value))


def nonempty(value):
    return isinstance(value, str) and bool(value.strip())


def valid_diagnostic(expected, *, warning=False):
    if not isinstance(expected, dict) or not nonempty(expected.get("diagnostic")):
        return False
    if not expected.keys() <= {"diagnostic", "at", "width", "message", "notes", "help"}:
        return False
    width = expected.get("width", 1)
    notes = expected.get("notes", [])
    code_pattern = "RL[0-9]{4}" if warning else "RL[123][0-9]{3}"
    return (bool(re.fullmatch(code_pattern, expected["diagnostic"]))
            and location(expected.get("at")) and type(width) is int and width > 0
            and all(nonempty(expected[key]) for key in ("message", "help") if key in expected)
            and isinstance(notes, list)
            and all(isinstance(n, dict) and n.keys() == {"message", "at"}
                    and nonempty(n["message"]) and location(n["at"]) for n in notes))


def valid(expected, *, module=False):
    if not isinstance(expected, dict):
        return False
    if module:
        if not isinstance(expected.get("args", []), list) or ("entry" in expected and not nonempty(expected["entry"])):
            return False
        expected = {k: v for k, v in expected.items() if k not in ("entry", "args")}
        if expected.keys() == {"launchError"}:
            return nonempty(expected["launchError"])
    if expected.keys() in ({"result", "suspensions"}, {"result", "suspensions", "warnings"}):
        count = expected["suspensions"]
        warnings = expected.get("warnings", [])
        return (isinstance(expected["result"], str) and type(count) is int and count >= 0
                and isinstance(warnings, list) and all(valid_diagnostic(w, warning=True) for w in warnings))
    if expected.keys() == {"diagnostic"}:
        code = expected["diagnostic"]
        return isinstance(code, str) and bool(re.fullmatch("RL3[0-9]{3}", code))
    return valid_diagnostic(expected)


def cases(root):
    for directory in sorted(root.glob("*/*")):
        if not directory.is_dir() or directory.parent.name == "events":
            continue
        sources = [p for p in (directory / "program.re", *directory.glob("*.relang")) if p.is_file()]
        if len(sources) != 1:
            raise ValueError(f"{directory}: expected one program.re or one .relang file")
        source = sources[0]
        expected = json.loads((directory / "expected.json").read_text(encoding="utf-8"))
        if not valid(expected, module=source.suffix == ".relang"):
            raise ValueError(f"{directory}: invalid expectation {expected!r}")
        yield source, expected


def diagnostic_blocks(stderr):
    # Isolate each header, location, frame and notes. Ignore unrelated JVM warnings.
    block = []
    for line in stderr.split("\n"):
        if re.match(r"(error|warning|info)\[RL[0-9]{4}\]: ", line):
            if block:
                yield block
            block = [line]
        elif block:
            block.append(line)
    if block:
        yield block


def matches_block(block, source, expected, severity):
    prefix = f"{severity}[{expected['diagnostic']}]: "
    if not block[0].startswith(prefix):
        return False
    if "message" in expected and block[0] != prefix + expected["message"]:
        return False
    at = expected["at"]
    if len(block) < 2 or block[1] != f" --> {source.name}:{at}":
        return False
    if "width" in expected:
        column = int(at.split(":")[1])
        pointer = "  | " + " " * (column - 1) + "^" * expected["width"]
        if len(block) < 5 or block[4] != pointer:
            return False
    if "notes" in expected:
        notes = [f"note: {n['message']} at {n['at']}" for n in expected["notes"]]
        if [line for line in block if line.startswith("note: ")] != notes:
            return False
    if "help" in expected:
        if [line for line in block if line.startswith("help: ")] != ["help: " + expected["help"]]:
            return False
    return True


def matches_diagnostic(stderr, source, expected):
    if "at" not in expected:
        return f"[{expected['diagnostic']}]" in stderr
    return any(matches_block(block, source, expected, "error") for block in diagnostic_blocks(stderr))


def matches_warnings(stderr, source, expected):
    warnings = [b for b in diagnostic_blocks(stderr) if not b[0].startswith("info[")]
    return len(warnings) == len(expected) and all(
        matches_block(block, source, warning, "warning") for block, warning in zip(warnings, expected)
    )


def run(binary, source, expected, state):
    pauses = expected.get("suspensions", 0)
    reports = []
    for step in range(pauses + 1):
        command = [binary, source]
        if source.suffix == ".relang":
            command.extend(["--root", source.parent])
            if "entry" in expected:
                command.extend(["--entry", expected["entry"]])
            if "args" in expected:
                command.extend(["--args", json.dumps(expected["args"], allow_nan=False)])
        if pauses or "launchError" in expected:
            command.extend(["--state-format", "protobuf", "--state-out", state])
        if step:
            command.extend(["--state-in", state])
        proc = subprocess.run(command, capture_output=True, text=True, timeout=30)
        if "warnings" in expected:
            reports.append(proc.stderr)
        if step < pauses:
            ok = proc.returncode == 75 and state.is_file() and state.stat().st_size > 0
        elif "launchError" in expected:
            ok = (proc.returncode == 1 and not proc.stdout and not state.exists()
                  and "Error: " + expected["launchError"] in proc.stderr.splitlines())
        elif "diagnostic" in expected:
            ok = proc.returncode == 1 and matches_diagnostic(proc.stderr, source, expected)
        else:
            ok = proc.returncode == 0 and proc.stdout.splitlines() == [f"Result: {expected['result']}"]
            if "warnings" in expected:
                ok = ok and matches_warnings("\n".join(reports), source, expected["warnings"])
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
