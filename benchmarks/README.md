# Comparing the ReLang interpreters

See the [loop and dispatch measurements](loop-dispatch.md) for the comparison
with Phase 5 and the [original measurements](results.md) for Phase 4.

Build both launchers with the [matching GraalVM](../README.md#prerequisites).
Run from the repository root on macOS or Linux with Python 3.9+ and `java` and
`javac` on your path. Keep other builds idle during measurement.

```sh
./gradlew :relang-core:installDist :relang-native:nativeCompile
python3 benchmarks/run.py --experiments

# Longer run for comparing loop and dispatch changes
python3 benchmarks/run.py --forks 5 --samples 2000 --experiments
```

To compare an earlier build, keep its installed library directory and native
binary together and use the same benchmark sources for each build.

```sh
python3 benchmarks/run.py --lib /path/to/old/relang-core/lib --native /path/to/old/relang
```

The runner prints separate tables for process startup, warm execution and optional
compiler experiments. Each row reports the median of three fresh processes.
Use `--forks` and `--samples` to change the defaults. The script runs both
interpreters sequentially. Wall-clock timings vary with system load and JIT activity.

## Measurements

- **Cold launch** covers starting the JVM or native executable, evaluating a
  function call that returns 42, and exiting. Peak RSS comes from `wait4`.
  Both backends share one native executable. Sizes are in bytes.
- **Throughput** counts evaluations to the first explicit checkpoint in a warmed
  JVM context. Each run creates fresh language state and captures its frames.
  After 80 warmups, time 500 evaluations by default. Exclude serialization, host dispatch,
  external effects and filesystem synchronization.
- **Restore p95** starts just before reading a Protobuf file and stops at the
  clock read inside `now()`, the first guest operation after the checkpoint.
  It includes file I/O, decoding, validation, binding and frame restoration.
  The source and context are warm and the file may be in the OS cache.
  Discard 40 warmups, then take the nearest-rank 95th percentile of 500 samples
  in each process. The host clock records the first read before the next commit.
- **Workloads** exercise 50 stack frames, 5,000 loop iterations, 48 pending
  handles, 48 synchronous calls, 48 locals with only one future read, and a
  resume after 96 untaken checkpoint branches. Two additional cases cover
  summing a range of 5,000 elements and evaluating 96 comparisons of a local
  variable with different constants. Each source is identical for both
  interpreters. Frame and slot counts come from the captured continuation.
  The dispatch workload uses literal false conditions. The branches workload
  exercises comparisons that the bytecode compiler evaluates at runtime.
  Both restore at the final checkpoint. Their throughput includes execution
  up to this checkpoint, so only the latency measurement includes resume dispatch.
- **Compiler experiments** use the internal bytecode driver, outside the CLI.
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

See the [migration plan](../specs/v0.1/Plan/bytecode-dsl-migration.md) for the
release criteria and interpretation of the measurements.
