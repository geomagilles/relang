# Bytecode loop and dispatch performance

> Historical results with the fallback runtime. The [warmed qualification](qualification.md)
> supersedes these measurements for the interpreter decision.

Compare [Phase 5](https://github.com/geomagilles/relang/commit/057b98e2a893e813a99d7d2c0cfff5da01b6d9a0)
with the optimized interpreter on macOS 26.5.1 arm64, GraalVM CE 25.6.5.1+2.1.
Both runs use the same [harness](README.md) and sources, with five independent
processes per configuration and 2,000 timed samples per warm process. Other builds
were idle during measurement. Results are medians across processes.
Both distributions use the fallback Truffle runtime.
The JVM can compile the interpreter itself, but these results do not cover
Truffle compilation of guest programs or steady-state native throughput.

## Execution to checkpoint

The first two numeric columns report JVM bytecode evaluations per second before and
after optimization. The last two compare optimized bytecode with the default
AST from the same build. Higher rates are better.

| Workload | Phase 5 | Optimized | Change | Current AST | vs AST |
|---|---:|---:|---:|---:|---:|
| While loop | 2,896 | 11,980 | +313.7% | 8,791 | +36.3% |
| Range loop | 2,733 | 7,550 | +176.2% | 10,353 | −27.1% |
| Literal branches | 37,732 | 48,161 | +27.6% | 47,845 | +0.7% |
| Runtime branches | 24,408 | 34,392 | +40.9% | 36,673 | −6.2% |
| Recursion | 13,626 | 14,424 | +5.9% | 8,338 | +73.0% |
| Calls | 33,042 | 36,805 | +11.4% | 39,422 | −6.6% |
| Handles | 10,995 | 12,419 | +13.0% | 14,089 | −11.9% |
| Locals | 23,904 | 26,450 | +10.7% | 28,940 | −8.6% |

The 5,000-iteration while loop ran 4.14 times as fast as Phase 5 bytecode.
Summing the range ran 2.76 times as fast. Both use a Truffle back edge and
compile operators once. Literal conditions can skip the test entirely.
Runtime branches still execute a comparison for each of the 96 conditions.
These figures include all the changes together, including caching the source
digest when capturing a checkpoint.

## Resume dispatch

The [isolated experiment](BytecodeExperiment.java) enters the generated
function at each of 96 valid restore sites, reloads one local and checks a
distinct return value. The median time per entry changed from 426.65 to
210.06 ns (−50.8%).
This experiment measures the generated path with arguments already prepared.

The next table shows the p95 time in **µs** from reading a Protobuf file
through the first resumed guest clock read. Lower times are better. The two
branch workloads restore at the final checkpoint. Their throughput above
includes evaluating the preceding branches.

| Workload | Phase 5 | Optimized | Change | Current AST | vs AST |
|---|---:|---:|---:|---:|---:|
| While loop | 100.0 | 98.5 | −1.5% | 92.3 | +6.7% |
| Range loop | 101.2 | 102.5 | +1.3% | 100.8 | +1.7% |
| Literal branches | 101.6 | 97.1 | −4.4% | 89.3 | +8.7% |
| Runtime branches | 114.6 | 107.3 | −6.4% | 107.4 | −0.1% |
| Recursion | 259.5 | 263.8 | +1.7% | 305.6 | −13.7% |
| Calls | 111.5 | 110.0 | −1.3% | 103.6 | +6.2% |
| Handles | 360.3 | 391.5 | +8.7% | 351.3 | +11.4% |
| Locals | 194.8 | 200.8 | +3.1% | 202.2 | −0.7% |

Both branch workloads had lower p95 latency than Phase 5. The end-to-end
improvement was smaller than the time saved in the isolated dispatcher.
Timing differences near the proposed limits need confirmation on the target
machines.

## Process startup and storage

| Launcher | Phase 5 ms | Optimized ms | Phase 5 peak MiB | Optimized peak MiB |
|---|---:|---:|---:|---:|
| AST JVM | 226.6 | 228.3 | 171.7 | 171.9 |
| Bytecode JVM | 225.1 | 237.7 | 172.8 | 177.1 |
| AST native | 11.0 | 9.7 | 17.6 | 17.5 |
| Bytecode native | 9.1 | 13.8 | 17.8 | 17.9 |

Native bytecode startup rose by 4.7 ms in the five-launch sample. A second
check alternating the old and new binaries for 25 launches each measured
7.60 ms for both, so the apparent startup regression did not reproduce.

The native executable shared by both backends grew from 27,959,464 to
27,992,632 bytes (+0.12%). Frame counts, saved slot counts and Protobuf
sizes stayed identical for each backend across both builds. A build change
still requires the original executable for in-flight work. The native
compatibility check rejected the other build's checkpoint with `RL3006`
on both backends, preserved the bytes and resumed successfully on the
original build.

## Decision

Keep the AST default. Compared with the same-build AST, range loop throughput
was 27.1% lower and p95 restore latency with 48 handles was 11.4% higher.
Those results miss the proposed 15% throughput and 10% latency targets.
The [original reference](results.md) used the Phase 4 AST and did not include
the new range and runtime branch cases. Confirm both workloads and the cost
of restoring many handles before widening the rollout.
