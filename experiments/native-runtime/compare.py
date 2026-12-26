"""Combine paired runs after verifying identical payload counts and checkpoint sizes."""

import csv
from pathlib import Path
import sys

if not __debug__:
    raise SystemExit("Run without -O so sample validation stays enabled.")

dest = Path(sys.argv[1])


def read(folder):
    with (dest / folder / "comparison.csv").open() as f:
        return list(csv.DictReader(f))


ref, bulk = read("reference"), read("bulk")
assert len(ref) == len(bulk) == 25
with (dest / "copy-comparison.csv").open("w", newline="") as f:
    out = csv.writer(f)
    keys = ["body_B", "stage", "input_B", "output_B", "calls_per_host"]
    hosts = ["native", "java"]
    out.writerow(
        keys
        + [
            h + "_" + k
            for h in hosts
            for k in ("reference_us", "bulk_us", "median_speedup", "reference_p95_us", "bulk_p95_us")
        ]
    )
    for a, b in zip(ref, bulk):
        assert all(a[k] == b[k] for k in keys)
        row = [a[k] for k in keys]
        for host in hosts:
            x, y = [float(r[host + "_median_us"]) for r in (a, b)]
            row += [x, y, round(x / y, 2), a[host + "_p95_us"], b[host + "_p95_us"]]
        out.writerow(row)
