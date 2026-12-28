# Phase 5 measurements

> Historical results with the fallback runtime. The [warmed qualification](qualification.md)
> supersedes these measurements for the interpreter decision.

Measured on 2026-12-26 on macOS 26.5.1 arm64 with GraalVM CE 25.6.5.1+2.1
and the matching Truffle release. The [harness](README.md) ran the same six
sources against [Phase 4](https://github.com/geomagilles/relang/commit/1f267c8d3e45f0aa0733b382adec4c1ea84a7ecb)
and Phase 5. The primary run reports medians across three fresh processes
with 500 samples per process after warmup for the JVM workloads. A second
run uses five processes and 2,000 samples each. These small, local runs
can detect large regressions. Close differences need more repetitions.

Phase 0 has no recorded performance baseline. Use the Phase 4 AST as the
reference for the proposed budgets and the Phase 5 AST to isolate the effect
of backend selection. Both builds use version 1 snapshots. This comparison
does not measure the storage cost of the earlier change in snapshot format.

## Cold launch and peak memory

| Target | Backend | Phase 4 ms | Phase 5 ms | Phase 4 MiB | Phase 5 MiB |
|---|---|---:|---:|---:|---:|
| JVM | AST | 230.4 | 233.2 | 172.1 | 172.3 |
| JVM | Bytecode | 223.7 | 227.9 | 171.3 | 173.4 |
| Native | AST | 10.1 | 10.8 | 17.3 | 17.5 |
| Native | Bytecode | 8.7 | 11.7 | 17.5 | 17.7 |

The shared native launcher grew from 26,007,384 to 27,959,464 bytes (+7.5%),
within the 20% limit. Peak RSS covers the short CLI process, including startup.
Use a long-running worker to assess retained heap and debugger overhead.

## Warm JVM execution

Each cell gives **executions per second / p95 restore time in µs**.
Higher throughput and lower latency are better. The final two columns compare
Phase 5 bytecode with the Phase 4 AST.

| Workload | Phase 4 AST | Phase 4 bytecode | Phase 5 AST | Phase 5 bytecode | Throughput | p95 |
|---|---:|---:|---:|---:|---:|---:|
| Recursion | 6,047 / 500.5 | 9,236 / 379.1 | 5,772 / 505.0 | 8,454 / 394.2 | +39.8% | −21.2% |
| Loop | 4,961 / 168.6 | 2,487 / 177.3 | 4,878 / 204.5 | 2,615 / 161.4 | −47.3% | −4.3% |
| Handles | 8,483 / 477.8 | 8,184 / 538.5 | 8,240 / 483.4 | 7,638 / 535.9 | −10.0% | +12.2% |
| Calls | 18,576 / 153.0 | 16,223 / 162.5 | 18,311 / 159.9 | 15,369 / 162.2 | −17.3% | +6.0% |
| Locals | 14,643 / 248.7 | 13,517 / 250.5 | 14,579 / 262.0 | 13,384 / 261.3 | −8.6% | +5.1% |
| Dispatch | 24,163 / 155.7 | 16,589 / 154.1 | 23,592 / 157.5 | 16,724 / 145.9 | −30.8% | −6.3% |

### Longer run

Repeat with `--forks 5 --samples 2000`. The columns and reference are the same
as above. The JVM can compile hot code during the timed window. Throughput
and latency depend on the run length, so compare within each table.

| Workload | Phase 4 AST | Phase 4 bytecode | Phase 5 AST | Phase 5 bytecode | Throughput | p95 |
|---|---:|---:|---:|---:|---:|---:|
| Recursion | 8,371 / 314.7 | 13,615 / 265.9 | 8,228 / 327.2 | 12,910 / 281.9 | +54.2% | −10.4% |
| Loop | 7,798 / 108.6 | 2,615 / 111.5 | 8,430 / 100.3 | 2,788 / 105.1 | −64.3% | −3.2% |
| Handles | 13,902 / 394.3 | 11,063 / 378.5 | 13,804 / 388.4 | 11,096 / 366.6 | −20.2% | −7.0% |
| Calls | 39,638 / 110.5 | 31,006 / 115.6 | 38,237 / 108.8 | 33,673 / 110.8 | −15.0% | +0.3% |
| Locals | 28,051 / 190.1 | 23,521 / 213.2 | 27,310 / 188.5 | 23,824 / 201.1 | −15.1% | +5.8% |
| Dispatch | 49,960 / 101.3 | 33,511 / 109.1 | 49,977 / 93.9 | 33,976 / 107.5 | −32.0% | +6.1% |

## Protobuf checkpoints

Sizes, frame counts and saved slot counts stayed the same across builds for
each backend. Each workload saves one frame except recursion, which saves 50.

| Workload | AST slots | Bytecode slots | AST bytes | Bytecode bytes | Size change |
|---|---:|---:|---:|---:|---:|
| Recursion | 147 | 97 | 2,722 | 2,036 | −25.2% |
| Loop | 1 | 1 | 330 | 342 | +3.6% |
| Handles | 48 | 48 | 7,703 | 7,715 | +0.2% |
| Calls | 1 | 1 | 329 | 341 | +3.6% |
| Locals | 48 | 48 | 839 | 851 | +1.4% |
| Dispatch | 0 | 0 | 320 | 332 | +3.8% |

All six workloads meet the 20% size limit. Synchronous sites affect generated
code and intermediate yields. These callers have already returned at the final
checkpoint, so their removal saves no bytes there.

## Isolated compiler experiments

These fixtures time execution to a yield and decoding an in-memory checkpoint
through completion. The previous table times a file read through the first
resumed clock observation. Compare each variant only with its paired control.

| Variant | Sites | Slots | Bytes | Median execution µs | p95 decode and resume µs |
|---|---:|---:|---:|---:|---:|
| Heap calls | 49 | 1 | 341 | 14.54 | 131.71 |
| Direct calls | 1 | 1 | 341 | 11.54 | 115.79 |
| All bindings | 1 | 48 | 851 | 8.29 | 176.46 |
| One live binding | 1 | 1 | 343 | 6.08 | 132.96 |

Removing 48 unnecessary suspension sites cut median time to the checkpoint by
20.6% in the isolated call fixture. Relative to Phase 4 bytecode, Phase 5 call throughput
fell 5.3% in the short run and rose 8.6% in the longer run. The two builds also differ
in instrumentation, dispatch and other runtime work. The experiment alone
cannot predict end-to-end performance.

Keeping just the one binding read after the checkpoint saved 508 bytes (59.7%)
and reduced p95 decode and resume by 24.7% in this fixture. The hand-pruned
layout would hide 47 variables from anyone attaching after a restart. Retain
named bindings until the debugger contract allows some to be unavailable.

## Rollout decision

Keep bytecode opt-in. In the primary run, the 15% throughput budget was exceeded for the loop,
dispatch and calls. The 10% p95 restore budget was exceeded for handles.
Even with the Phase 5 AST as the comparison, loop and dispatch throughput
were 46.4% and 29.1% lower. Recursion performed well, with 46.5% higher
throughput and 21.9% lower restore p95 against the same-build AST.

In the longer run, loop and dispatch throughput again missed the budget,
by a wide margin. Relative to the Phase 4 AST they were 64.3% and 32.0%
lower. Handles lost 20.2% throughput but restored 7.0% faster. Calls and
locals were close to the throughput threshold. Every longer-run p95 was
within budget against the Phase 4 AST. Against the Phase 5 AST, dispatch
restore p95 rose 14.5% (93.9 to 107.5 µs).

Profile loop back edges and the cost of executing statements between resume
points first. Repeat the comparisons on deployment hardware with representative
workflows and a sustained load before [Phase 6](../development/history/bytecode-dsl-migration.md).
