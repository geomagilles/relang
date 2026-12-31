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


def valid_file(item, module):
    return "file" not in item or (module and nonempty(item["file"]) and
            re.fullmatch(r"[a-zA-Z_]\w*(/[a-zA-Z_]\w*)*\.relang", item["file"], re.ASCII) is not None)


def valid_diagnostic(expected, *, warning=False, module=False):
    if not isinstance(expected, dict) or not nonempty(expected.get("diagnostic")):
        return False
    if not expected.keys() <= {"diagnostic", "at", "width", "message", "notes", "help", "file"}:
        return False
    if not valid_file(expected, module):
        return False
    width = expected.get("width", 1)
    notes = expected.get("notes", [])
    code_pattern = "RL[0-9]{4}" if warning else "RL[123][0-9]{3}"
    return (bool(re.fullmatch(code_pattern, expected["diagnostic"]))
            and location(expected.get("at")) and type(width) is int and width > 0
            and all(nonempty(expected[key]) for key in ("message", "help") if key in expected)
            and isinstance(notes, list)
            and all(isinstance(n, dict) and n.keys() <= {"message", "at", "file"}
                    and nonempty(n.get("message")) and location(n.get("at"))
                    and valid_file(n, module) for n in notes))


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
                and isinstance(warnings, list) and all(valid_diagnostic(w, warning=True, module=module) for w in warnings))
    if expected.keys() == {"diagnostic"}:
        code = expected["diagnostic"]
        return isinstance(code, str) and bool(re.fullmatch("RL3[0-9]{3}", code))
    return valid_diagnostic(expected, module=module)


def cases(root):
    for directory in sorted(root.glob("*/*")):
        if not directory.is_dir() or directory.parent.name in {"events", "src"}:
            continue
        script = directory / "program.re"
        modules = [p for p in directory.rglob("*.relang") if p.is_file()]
        if script.is_file() == bool(modules):
            raise ValueError(f"{directory}: expected either program.re or a module tree")
        expected = json.loads((directory / "expected.json").read_text(encoding="utf-8"))
        if not valid(expected, module=bool(modules)):
            raise ValueError(f"{directory}: invalid expectation {expected!r}")
        if not modules:
            yield script, expected
            continue
        candidates = [p for p in modules if p.parent == directory]
        if len(candidates) > 1:
            entry = expected.get("entry", "")
            module, _, function = entry.rpartition(".")
            candidates = [p for p in candidates if p.stem == module and function]
        if len(candidates) != 1:
            raise ValueError(f"{directory}: select exactly one root module with entry")
        yield candidates[0], expected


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
    filename = expected.get("file", source.name)
    if len(block) < 2 or block[1] != f" --> {filename}:{at}":
        return False
    if "width" in expected:
        column = int(at.split(":")[1])
        pointer = "  | " + " " * (column - 1) + "^" * expected["width"]
        if len(block) < 5 or block[4] != pointer:
            return False
    if "notes" in expected:
        notes = []
        for note in expected["notes"]:
            site = note["at"]
            if source.suffix == ".relang":
                site = f"{note.get('file', source.name)}:{site}"
            notes.append(f"note: {note['message']} at {site}")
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


def timer_event(stderr, deadlines, step, timestamp):
    # These fixtures leave requests unanswered. Fire their deadlines just like timers.
    records = [json.loads(line) for line in stderr.splitlines() if line.startswith("{")]
    if len(records) != 1 or records[0].get("phase") != "commit":
        raise ValueError(f"step {step}: expected one committed trace, got {stderr}")
    for command in records[0]["commands"]:
        operation = command["operationId"]
        if command["kind"] in {"RegisterTimer", "Dispatch"}:
            deadlines[operation] = command["deadline"]
        elif command["kind"] == "Release":
            deadlines.pop(operation, None)
    if not deadlines:
        raise ValueError(f"step {step}: no deadline to fire in {stderr}")
    # Equal deadlines retain registration order, including across several restarts.
    operation = min(deadlines, key=deadlines.get)
    fired_at = max(timestamp, deadlines.pop(operation))
    return {"executionId": "conformance", "eventId": f"fire-{step}", "type": "TimerFired",
            "operationId": operation, "timestamp": fired_at, "firedAt": fired_at}


def run(binary, source, expected, state):
    pauses = expected.get("suspensions", 0)
    reports = []
    deadlines = {}
    event = {"executionId": "conformance", "eventId": "start", "type": "Start", "timestamp": 1000}
    for step in range(pauses + 1):
        command = [binary, source]
        if source.suffix == ".relang":
            command.extend(["--root", source.parent])
            if "entry" in expected:
                command.extend(["--entry", expected["entry"]])
            if "args" in expected:
                command.extend(["--args", json.dumps(expected["args"], allow_nan=False)])
        if pauses or "launchError" in expected:
            command.extend(["--state-format", "protobuf", "--state-out", state, "--trace",
                            "--event" if step else "--input", json.dumps(event)])
        if step:
            command.extend(["--state-in", state])
        proc = subprocess.run(command, capture_output=True, text=True, timeout=30)
        if "warnings" in expected:
            reports.append(proc.stderr)
        if step < pauses:
            ok = proc.returncode == 75 and state.is_file() and state.stat().st_size > 0
            if ok:
                event = timer_event(proc.stderr, deadlines, step, event["timestamp"])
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
