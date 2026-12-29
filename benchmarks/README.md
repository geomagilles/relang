# Measuring ReLang

See the [qualification results](qualification.md) for the architecture decision.
The [loop and dispatch results](loop-dispatch.md) and [Phase 5 measurements](results.md)
record the earlier interpreter-only experiments.

Build both launchers with the [matching GraalVM](../CONTRIBUTING.md#prerequisites).
Run from the repository root on macOS or Linux with Python 3.9+ and `java` and
`javac` on your path. Keep other builds idle during measurement.

```sh
./gradlew :relang-runner:installDist :relang-native:nativeCompile
python3 benchmarks/run.py --experiments

# Longer run for comparing changes
python3 benchmarks/run.py --forks 5 --warmup 40000 --samples 4000 --experiments
```

Each main workload runs in its own JVM. Use the matching GraalVM for both
`java` and `javac`. The runner enables synchronous Truffle compilation and
examines the compilation trace before accepting a row. A guest root must
reach Tier 2 before throughput timing begins. Compilation failures anywhere
in that process invalidate the row. The harness also rejects guest compilation
or deoptimization inside either timed interval. If warmup is insufficient, increase
`--warmup`. Traces identify compilation events. A guest can still change
its behavior and deoptimize on new inputs.

Use `--lib` and `--native` to point to a compatible installation.
Each row reports the median of three fresh processes by default. Keep the
workloads, GraalVM version and hardware fixed between runs. Startup includes
the cost of launching a new process. JVM throughput and restore timings
exclude startup. Native throughput is outside this harness.

## Measurements

- **Cold launch** covers starting the JVM or native executable, evaluating a
  function call that returns 42, and exiting. Peak RSS comes from `wait4`.
  Sizes are in bytes.
- **Throughput** counts evaluations to the first timer wait in a warmed
  JVM context. Each run creates fresh language state and captures its frames.
  After 20,000 warmups, take the median rate of five blocks of 2,000 evaluations
  by default. Exclude file persistence, host dispatch,
  external effects and filesystem synchronization.
- **Restore p95** starts just before reading a Protobuf file and stops at the
  clock read inside `now()`, the first guest operation after the checkpoint.
  It includes file I/O, decoding, timer delivery, validation, binding and frame restoration.
  The source and context are warm and the file may be in the OS cache.
  Discard 20,000 restores, then take the nearest-rank 95th percentile of 2,000 samples
  in each process. The host clock records the first read before the next commit.
- **Workloads** exercise 50 stack frames, 5,000 loop iterations, 48 pending
  handles, 48 synchronous calls, 48 locals with only one future read, and a
  resume after 96 untaken timer branches. Two additional cases cover
  summing a range of 5,000 elements and evaluating 96 comparisons of a local
  variable with different constants. Frame and slot counts come from the captured continuation.
  The dispatch workload uses literal false conditions. The branches workload
  exercises comparisons that the bytecode compiler evaluates at runtime.
  Both restore at the final checkpoint. Their throughput includes execution
  up to this checkpoint, so only the latency measurement includes resume dispatch.
- **Compiler experiments** use the internal bytecode driver, outside the CLI.
  These optional microbenchmarks have their own warmups and no Tier 2 gate.
  Compare heap yields against direct leaf calls and all saved locals against
  a hand-pruned fixture. These time execution to a yield and in-memory Protobuf
  decoding through return, respectively. They verify the restored result and
  expected site and slot counts. Only the fixture drops named locals. It cannot
  model a debugger attaching later to inspect otherwise unused variables.
- **Dispatch experiment** runs with `--experiments` and measures the generated
  root's resume entry separately. Prebuilt arguments select one of 96 valid
  sites, restore a local and return a unique literal. Each sweep visits all
  sites in a different order and checks every result. After 200 warmup sweeps,
  report the median time per sweep divided by 96 in nanoseconds. The timing
  includes the root call and result check. It excludes decoding, stack validation
  and argument preparation, which the regular restore benchmark covers.

See the [migration plan](../development/history/bytecode-dsl-migration.md) for the
release criteria and interpretation of the measurements.
