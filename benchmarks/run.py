"""Measure an installed ReLang core distribution and its native launcher on macOS/Linux."""
import argparse
import os
from pathlib import Path
import statistics
import subprocess
import sys
import tempfile
import time


def measure(command, output):
    start = time.perf_counter_ns()
    with output.open("wb") as stream:
        process = subprocess.Popen(command, stdout=stream, stderr=subprocess.STDOUT)
        _, status, usage = os.wait4(process.pid, 0)
        process.returncode = os.waitstatus_to_exitcode(status)
    duration = (time.perf_counter_ns() - start) / 1e6
    if process.returncode or b"Result: 42" not in output.read_bytes():
        raise RuntimeError(output.read_text())
    rss = usage.ru_maxrss / (1024 ** 2 if sys.platform == "darwin" else 1024)
    return duration, rss


def report(command, forks, columns):
    rows = []
    for _ in range(forks):
        result = subprocess.run(command, text=True, capture_output=True, timeout=120)
        if result.returncode:
            raise RuntimeError(result.stderr)
        rows.append(result.stdout.strip().split(","))
    if any(row[:columns] != rows[0][:columns] for row in rows):
        raise RuntimeError(f"Inconsistent state sizes for {rows[0][:columns]}")
    times = [statistics.median(map(float, col)) for col in list(zip(*rows))[columns:]]
    print(",".join([*rows[0][:columns], *(f"{v:.2f}" for v in times)]), flush=True)


def run(args, work):
    cp = os.pathsep.join([str(work), str(args.lib / "*")])
    source = work / "cold.re"
    source.write_text("fn inc(x: Int): Int = x + 1; inc(41);\n")
    subprocess.run(["javac", "-cp", cp, "-d", work, Path(__file__).with_name("BackendBenchmark.java")], check=True)
    print("backend,target,cold_ms,peak_mib,native_bytes")
    for backend in ("ast", "bytecode"):
        option = "-Dpolyglot.relang.Backend=" + backend
        for target, command in (("native", [args.native, option]),
                                ("jvm", ["java", option, "-cp", cp, "com.relang.ReLangLauncher"])):
            results = [measure([*command, source], work / "log") for _ in range(args.forks)]
            ms, rss = (statistics.median(column) for column in zip(*results))
            size = args.native.stat().st_size if target == "native" else ""
            print(f"{backend},{target},{ms:.1f},{rss:.1f},{size}", flush=True)

    print("backend,workload,frames,slots,protobuf_bytes,executions_per_sec,p95_restore_us")
    for case in ("recursive", "loop", "handles", "calls", "locals", "dispatch", "range", "branches"):
        for backend in ("ast", "bytecode"):
            report(["java", "-cp", cp, "BackendBenchmark", backend, case, str(args.samples), work / "state.pb"],
                   args.forks, 5)

    if args.experiments:
        subprocess.run(["javac", "-cp", cp, "-d", work, Path(__file__).with_name("BytecodeExperiment.java")], check=True)
        print("variant,sites,slots,protobuf_bytes,median_execution_us,p95_decode_and_resume_us")
        for variant in ("calls-yield", "calls-direct", "locals-all", "locals-live"):
            command = ["java", "-cp", cp, "com.relang.bytecode.BytecodeExperiment", variant, str(args.samples)]
            report(command, args.forks, 4)
        print("variant,sites,median_ns_per_entry")
        report(["java", "-cp", cp, "com.relang.bytecode.BytecodeExperiment", "dispatch", str(args.samples)],
               args.forks, 2)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--lib", type=Path, default=Path("relang-core/build/install/relang-core/lib"))
    parser.add_argument("--native", type=Path, default=Path("relang-native/build/native/nativeCompile/relang"))
    parser.add_argument("--samples", type=int, default=500)
    parser.add_argument("--forks", type=int, default=3)
    parser.add_argument("--experiments", action="store_true", help="Run Phase 5 compiler variants")
    args = parser.parse_args()
    if min(args.forks, args.samples) < 1:
        parser.error("Use positive sample and fork counts")
    with tempfile.TemporaryDirectory() as directory:
        run(args, Path(directory))
