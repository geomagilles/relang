"""Validate all advancing executions before reporting latency percentiles in microseconds."""

from collections import defaultdict
import csv
from math import ceil
from pathlib import Path
from statistics import median, mean
import sys

if not __debug__:
    raise SystemExit("Run without -O so sample validation stays enabled.")

dest = Path(sys.argv[1])
sizes = {0: 5000, 1024: 5000, 10240: 3000, 102400: 1000, 1048576: 300}
stages = ("receive", "carry", "release", "after", "consume")
paired = "--paired" in sys.argv
hosts = {"native": 5, "java": 5}
if not paired:
    hosts["profile"] = 3
summary, by_run, phases, comparison = [], [], [], []
lookup = {}


def us(ns):
    return round(ns / 1000, 4)


def stats(v):
    v = sorted(v)
    return [
        len(v),
        us(median(v)),
        us(v[ceil(0.95 * len(v)) - 1]),
        us(v[ceil(0.99 * len(v)) - 1]),
        us(mean(v)),
        us(v[-1]),
    ]


def save(name, cols, rows):
    with (dest / name).open("w", newline="") as f:
        out = csv.writer(f)
        out.writerow(cols.split())
        out.writerows(rows)


def analyze(host, runs):
    samples = defaultdict(lambda: defaultdict(list))
    counters = defaultdict(list)
    sizes_seen = {}
    cycles = defaultdict(set)
    with (dest / (host + ".csv")).open() as f:
        rows = csv.reader(f)
        assert next(rows)[7] == "ns"
        for row in rows:
            run, h, n, cycle, stage, before, after, ns, *parts = row
            run, n, cycle, before, after, ns = map(int, (run, n, cycle, before, after, ns))
            assert host == h and stage in stages and n in sizes and ns > 0
            key = n, stage
            assert sizes_seen.setdefault(key, (before, after)) == (before, after)
            assert cycle not in cycles[run, n, stage]
            cycles[run, n, stage].add(cycle)
            samples[key][run].append(ns)
            if host == "profile":
                a, b, c, d, e, g = map(int, parts)
                assert a + b + c + d + e + g <= ns and min(a, b, c, d, e, g) >= 0
                counters[key].append((ns, a, b, g, c, d, e, 100 * (b + d) / ns, 100 * (a + e) / ns))
    for n, count in sizes.items():
        # A body crosses two checkpoints. No output after the function returns can contain it.
        initial, full = sizes_seen[n, "receive"]
        small = sizes_seen[n, "release"][1]
        # Allow Protobuf length prefixes and the retained integer to grow relative to the empty body.
        empty_initial, empty_full = sizes_seen[0, "receive"]
        empty_small = sizes_seen[0, "release"][1]
        assert initial == empty_initial > 0 and min(empty_full, empty_small) > 0
        assert 0 <= full - empty_full - n <= 64
        assert 0 <= small - empty_small <= 9
        assert sizes_seen[n, "carry"] == (full, full)
        assert sizes_seen[n, "release"] == (full, small)
        assert sizes_seen[n, "after"] == (small, small)
        assert sizes_seen[n, "consume"] == (initial, small)
        for stage in stages:
            key = n, stage
            label = [host, n, stage, *sizes_seen[key]]
            assert set(samples[key]) == set(range(1, runs + 1))
            for r, values in sorted(samples[key].items()):
                assert cycles[r, n, stage] == set(range(count // 2 if host == "profile" else count))
                by_run.append([*label, r, *stats(values)])
            combined = stats([x for v in samples[key].values() for x in v])
            medians = [median(v) for v in samples[key].values()]
            summary.append([*label, runs, *combined, us(min(medians)), us(max(medians))])
            lookup[host, n, stage] = [*sizes_seen[key], *combined]
            if host == "profile":
                *ns, wire, copies = [median(v) for v in zip(*counters[key])]
                phases.append(
                    [
                        n,
                        stage,
                        *sizes_seen[key],
                        len(counters[key]),
                        *map(us, ns),
                        round(wire, 2),
                        round(copies, 2),
                    ]
                )
    print(host, sum(len(v) for v in cycles.values()), "timed calls verified")


for host, runs in hosts.items():
    analyze(host, runs)

for n in sizes:
    for stage in stages:
        native, java = [lookup[h, n, stage] for h in ("native", "java")]
        assert native[:3] == java[:3] and (paired or native[:2] == lookup["profile", n, stage][:2])
        comparison.append([n, stage, *native[:6], *java[3:6]])

prefix = "host body_B stage input_B output_B "
fields = "calls median_us p95_us p99_us mean_us max_us"
save("summary.csv", prefix + "runs " + fields + " min_run_median_us max_run_median_us", summary)
save("by-run.csv", prefix + "run " + fields, by_run)
if not paired:
    save(
        "phases.csv",
        "body_B stage input_B output_B calls median_us copy_in_us parse_state_us checks_event_us step_and_checks_us serialize_state_us frame_copy_out_us state_wire_pct boundary_pct",
        phases,
    )
save(
    "comparison.csv",
    "body_B stage input_B output_B calls_per_host native_median_us native_p95_us native_p99_us java_median_us java_p95_us java_p99_us",
    comparison,
)
