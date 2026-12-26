# In-process ReLang checkpoint experiment

How much time does a runner spend resuming a workflow when a large reply must survive another wait? This experiment loads compiled ReLang modules into one native library, feeds each serialized checkpoint to a fresh execution and measures the complete call from C and Java 25. See the [measurements](BENCHMARK.md) for the original benchmark and its limits.

## Check Java and native interoperability

Set `JAVA_HOME` to GraalVM Community 25.6.5.1 with Native Image. The Gradle build also needs a JDK 21 toolchain.
Run from this directory.

```sh
./build.sh events
./check.sh events
```

This builds the [shared library](../../relang-native/README.md#shared-library) and compiles the examples using
[StepProgram](../../relang-core/README.md#event-driven-execution) in the current checkout.
The [Java 25 runner](Runner.java) uses the foreign function and memory API. Its `step(long, byte[])`
method passes the same Protobuf bytes as `StepProgram.step(byte[])`.

[CheckEvents](tests/CheckEvents.java) drives [two HTTP actions and a store](examples/events.re).
It compares each JVM and native response byte for byte, delivers the second result first,
checks duplicate and conflicting replies, evicts the module, and resumes Java state in a new native handle.
The test supplies synthetic replies. A real runner owns persistence, publication, retries and action execution.

## Run the checkpoint benchmarks

The C driver uses Apple's monotonic clock and macOS shared libraries. Put Java 25, Apple clang and Python 3 on PATH.
The original host benchmark used JDK 25.0.1.

```sh
./build.sh
./check.sh
./measure.sh primary
./measure.sh paired
```

The recorded [measurements](BENCHMARK.md) used the earlier test interpreter pinned by commit `161e317`.
Use that revision to reproduce the historical setup. Current builds use the live compiler, typed resume layouts and
event state. Their snapshot sizes and timings can differ.

- **Checks** cover reachable results, aliases, cycles, nested suspensions, 1,001 sequential events, module identity and full Protobuf payloads before and after a reload.
- **Primary** measures the reference runtime and a separate build with phase timers.
- **Paired** alternates between the reference runtime and a build using bulk copies. The C driver checks the loaded variant before recording samples.

Each benchmark prints the path of a fresh results directory under `build/`. Raw CSV files use nanoseconds. The summaries use microseconds. The [stage comparison](results/comparison.csv), [phase medians](results/phases.csv) and [copy comparison](results/copy-comparison.csv) preserve the original measurements. The two programs use deterministic byte arrays. No HTTP server, broker or database is involved.

## Benchmark adapters

The benchmark variants add `relang_step_long` and `relang_step_bytes` to the shared library.
Both translate the single-wait [C driver](bodies.c) and [Java driver](BodyBench.java) inputs to the core step API.
They support the benchmark programs, which issue one `pending()` action per wait and return an integer.
Tag 1 precedes a 36-byte operation ID and a serialized `StepState`. Tag 0 precedes the final big-endian signed 64-bit result.

[SnapshotHandles](../../relang-core/src/main/java/com/relang/bytecode/SnapshotHandles.java) collects outstanding operations
and handles reachable from saved frames, intermediate operands and other results. The [retained body](examples/retain.re)
stays in a function frame across waits. The [immediate consumer](examples/consume.re) returns its length before the next wait.
