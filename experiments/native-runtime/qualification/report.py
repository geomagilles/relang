"""Pool equal-sized independent runs, preserving each individual timing for reanalysis."""
import csv
import gzip
import math
import sys
from collections import defaultdict
from pathlib import Path

root = Path(sys.argv[1])
groups = defaultdict(list)
with (root / "states.csv").open() as source:
    states = {(r["trace"], int(r["event"])): r for r in csv.DictReader(source)}

with gzip.open(root / "timings.csv.gz", "wt", newline="") as output:
    raw = csv.writer(output)
    raw.writerow(["host", "run", "trace", "cycle", "event", "ns"])
    for host in ("c", "java"):
        for run in range(1, 6):
            expected = {(key, cycle, event) for key, event in states
                        for cycle in range(1 if key == "loop-0" else 40)}
            expected.update((phase, 0, 0) for phase in ("library", "isolate", "load", "execute"))
            expected.update(("reload", i, 0) for i in range(40))
            with (root / f"{host}-{run}.csv").open() as source:
                for key, cycle, event, ns in csv.reader(source):
                    event = int(event)
                    expected.remove((key, int(cycle), event))
                    raw.writerow([host, run, key, cycle, event, ns])
                    stage = "setup"
                    if key == "loop-0":
                        stage = "start" if not event else f"events-{(event - 1) // 250 + 1}"
                    elif (key, event) in states:
                        stage = ["start", "receive", "carry", "finish"][event]
                    groups[host, key, stage].append(int(ns))
            if expected:
                raise ValueError(f"Missing samples for {host} run {run}")

with (root / "summary.csv").open("w", newline="") as output:
    summary = csv.writer(output, lineterminator="\n")
    summary.writerow(["host", "trace", "stage", "samples", "p50_ns", "p95_ns"])
    for group, values in groups.items():
        values.sort()
        summary.writerow([*group, len(values), *(values[math.ceil(len(values) * p) - 1] for p in (.5, .95))])
