# Phase 5b — Truffle compilation and recovery

Measured on macOS arm64 with GraalVM CE 25.6.5.1+2.1 and Truffle 25.6.5.1.
The [earlier measurements](loop-dispatch.md) used the fallback runtime.
Those numbers describe a different execution mode.

## Before consolidation

Starting from [the loop and dispatch revision](https://github.com/geomagilles/relang/commit/cfef29b1a34a012d6b9cd647b78fb6bfb09ed4d8),
the qualification build added the optimizing Truffle runtime and moved host
work outside guest compilation. Both interpreters used the same distribution.
The AST also needed a fixed loop start for partial evaluation, a transfer to
the interpreter for late call-site initialization and boundaries around frame
capture and slot lookup. The bytecode compiler emitted constant unary operands.
The measurements therefore apply to the instrumented qualification build.

Each cell reports the median of three fresh JVMs. Each JVM used one cached
source and context, synchronous Truffle compilation and compilation tracing.
The harness discarded 20,000 evaluations, took the median rate of five blocks
of 2,000 evaluations, then discarded 20,000 restores and timed 2,000 more.
Restore p95 includes file read, Protobuf decode, validation, binding and entry
into the first clock read. There is no provider I/O in that measurement.
See the [workload definitions](BackendBenchmark.java).

| Workload | AST eval/s | Bytecode eval/s | AST p95 µs | Bytecode p95 µs | AST bytes | Bytecode bytes |
|---|---:|---:|---:|---:|---:|---:|
| While, 5,000 turns | 32,350 | 225,916 | 17.5 | 21.1 | 330 | 342 |
| Range, 5,000 terms | 34,591 | 47,961 | 19.6 | 19.4 | 346 | 348 |
| 96 untaken checkpoints | 238,239 | 317,729 | 20.8 | 22.5 | 320 | 332 |
| 96 comparisons | 151,066 | 243,200 | 23.3 | 23.9 | 329 | 341 |
| Recursion, 50 frames | 47,250 | 68,810 | 82.0 | 62.1 | 2,722 | 2,036 |
| 48 direct calls | 171,884 | 192,749 | 22.9 | 20.9 | 329 | 341 |
| 48 locals | 124,189 | 130,965 | 37.5 | 39.4 | 839 | 851 |
| 48 pending handles | — | 60,475 | — | 84.0 | 7,703 | 7,715 |

All 24 bytecode processes and 21 of 24 AST processes compiled a guest root
at Tier 2 before timing throughput. All three AST handle runs failed code
installation because the generated code was too large. Their snapshot sizes
remain comparable. No guest compilation event occurred during the timed
restore samples. Compilation can recur when a process first switches from
normal entry to restore, which is why each path needs its own warmup.

The range workload improved by 39% and the while workload by 6.98×. All seven
comparable throughput medians met the proposed 15% loss budget. Snapshot size
growth stayed below 4%. The recursive snapshot saved 97 slots instead of 147.
The while restore median of per-process p95s increased by 3.6 µs (20.6%),
above the proposed 10% limit. This comparison does not certify the operating
budget across all cases. Short local runs are sensitive to JIT activity,
filesystem cache state and machine load. Production latency needs measurement
on the target hardware with representative workflows.

## After consolidation

The [current harness](README.md) measures one interpreter. It rejects a sample
if the guest never reaches Tier 2, compilation fails or a guest compilation
event occurs inside a timed interval. The consolidated interpreter reuses the
source digest computed during compilation on each resume. It still checks
module identity, caller relationships, slots and snapshot integrity before
observing a result or consuming a frame.

The clean single-interpreter build passed the trace checks in all 24 JVMs.
Run `python3 benchmarks/run.py --experiments` with the matching GraalVM to
repeat these measurements. Optional compiler experiments are separate from
the main workload table.

| Workload | Evaluations/s | Restore p95 µs | Protobuf bytes |
|---|---:|---:|---:|
| While | 224,115 | 22.8 | 342 |
| Range | 55,381 | 18.0 | 348 |
| 96 untaken checkpoints | 333,435 | 22.3 | 332 |
| 96 comparisons | 230,927 | 23.4 | 341 |
| Recursion | 73,304 | 61.5 | 2,036 |
| Direct calls | 189,475 | 21.7 | 341 |
| Locals | 145,274 | 36.0 | 851 |
| Pending handles | 59,635 | 81.4 | 7,715 |

Median cold launch took 8.3 ms for the native executable and 253.0 ms for
the JVM. Peak RSS was 17.8 MiB and 192.3 MiB respectively. The native binary
shrank from 27,992,632 to 27,810,424 bytes (0.65%). The isolated resume
dispatch experiment took 210 ns per entry across 96 sites. That experiment
excludes file access and validation and has its own warmup.

### Sensitivity to warmup

The while restore p95 was still above the proposed budget in the first
consolidated run. A follow-up used 40,000 warmups for **each** phase, 5,000
samples per block and five fresh JVMs per version. Each pair used the same
trace checks and workload. The order alternated between the qualification
AST and the consolidated build.

| Version | Per-process restore p95s in µs | Median p95 µs | Median evaluations/s |
|---|---|---:|---:|
| AST | 13.6, 13.8, 14.3, 16.6, 15.1 | 14.3 | 33,320 |
| Bytecode | 16.7, 13.9, 15.5, 14.8, 16.6 | 15.5 | 344,025 |

The longer comparison puts the gap at 1.2 µs (8.4%). The distributions overlap.
Changing warmup and sample count together cannot isolate the cause. The
direction of the throughput gain is consistent, but neither a fixed speedup
nor a production p95 guarantee follows from these local runs.
