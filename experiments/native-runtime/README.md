# In-process ReLang checkpoint experiment

How much time does a runner spend resuming a workflow when a large reply must survive another wait? This experiment loads compiled ReLang modules into one native library, feeds each serialized checkpoint to a fresh execution and measures the complete call from C and Java 25. See the [measurements](BENCHMARK.md) for the original benchmark and its limits.

## Reproduce the measurements

Run from this directory on macOS with Apple silicon. The C driver uses Apple's monotonic clock and the scripts load macOS shared libraries. Set `JAVA_HOME` to GraalVM Community 25.6.5.1 with Native Image. The pinned Gradle build also needs a JDK 21 toolchain. Put Java 25, Apple clang and Python 3 on PATH. The original host benchmark used JDK 25.0.1.

```sh
./build.sh
./check.sh
./measure.sh primary
./measure.sh paired
```

The build pins the core and test compiler to `6e3b379a62157da1017c78f519e1d89111ddd0d5` for the measured bytecode layout. That commit must be in the local Git history. With a shallow clone, fetch the history containing that commit first. The script extracts the core under `build/`, enables serialization on the test compiler's root nodes, compiles the examples and builds three library variants. This isolates the prototype from the production backend and the normal Gradle build.

- **Checks** cover reachable results, aliases, cycles, nested suspensions, 1,001 sequential events, module identity and full Protobuf payloads before and after a reload.
- **Primary** measures the reference runtime and a separate build with phase timers.
- **Paired** alternates between the reference runtime and a build using bulk copies. The C driver checks the loaded variant before recording samples.

Each benchmark prints the path of a fresh results directory under `build/`. Raw CSV files use nanoseconds. The summaries use microseconds. The [stage comparison](results/comparison.csv), [phase medians](results/phases.csv) and [copy comparison](results/copy-comparison.csv) preserve the original measurements. The two programs use deterministic byte arrays. No HTTP server, broker or database is involved.

## Runner contract

The runner creates a GraalVM isolate once. It loads a module with `relang_load`, retains the numeric handle and unloads it when done. The [Java runner](Runner.java) uses the foreign function and memory API. The [C driver](bodies.c) uses the generated header.

1. Start with `relang_step` and null snapshot and operation pointers.
2. On suspension, persist the operation ID, module identity and Protobuf bytes returned by the library. Resume with that ID and either an integer via `relang_step` or a body via `relang_step_bytes`.
3. Tag 1 precedes a 36-byte ASCII operation ID and a checkpoint. Tag 0 precedes the final big-endian signed 64-bit result. Positive return values give the reply length. Negative values indicate unknown module (-1), mismatched module (-2), mismatched operation (-3), invalid input or execution failure (-4), or insufficient output capacity (-5).

[SnapshotHandles](src/SnapshotHandles.java) collects outstanding operations and handles reachable from saved frames, intermediate operands and other results. The [retained body](examples/retain.re) stays in a function frame across waits. The [immediate consumer](examples/consume.re) returns its length before the next wait.

## Scope

Use only trusted modules and checkpoints built for this demo. The compiler supports a subset of ReLang and skips production type checking. The module digest identifies the expected code version. The runner must retain the matching module bytes across restarts. The registry and profiling state assume one attached thread per isolate. The examples size response buffers for one body and bounded frame metadata. The experiment has no transactional persistence, dispatch, retry, deduplication or compensation handling.
