# Native builds and embedding

Run commands from the repository root with a JDK 21 compilation toolchain and GraalVM
Community 25.6.5.1. Set `JAVA_HOME` and `GRAALVM_HOME` to that GraalVM and add its
`bin` directory to `PATH`. Check `native-image --version`. Use the same version as
the Truffle libraries in `gradle/libs.versions.toml`.

## Native interpreter

Build once, then pass the source file to the executable. This command uses
[the greeting program](tutorial-getting-started.md).

```bash
./gradlew :relang-native:nativeCompile
./relang-native/build/native/nativeCompile/relang hello.re
```

## Standalone executable

The compiler embeds the script or the selected module and all its dependencies.
A moved executable runs without access to the original source files.

```bash
./gradlew :relang-compiler:run --args="$PWD/hello.re -o $PWD/hello"
./hello
```

To compile the [module example](reference-cli.md), select the entry at build
time and supply arguments to the resulting executable.

```bash
./gradlew :relang-compiler:run --args="--root $PWD/src --entry shop.orders.total $PWD/src/shop/orders.relang -o $PWD/orders"
./orders --args '[2,1.5]'
```

Both forms can use [worker snapshots](reference-state-format.md).

## One-event programs

Use `relangc --step` to embed the checked step module. The resulting executable
requires [a binary event request](reference-cli.md#one-event-per-process) on
each invocation. With a start request in `request.pb`, run the following
commands from the repository root.

```bash
relangc --step conformance/events/queued/program.re -o ./orders-step
./orders-step --step request.pb > response.pb
```

The program emits one binary response and exits. A new process can handle
the next event without access to the original source tree.

## Shared library

```bash
./gradlew :relang-native:stepLibrary
```

The library and C headers appear under `relang-native/build/native/stepLibrary/`.
This API runs a compiled `.rbc` module. Use `StepProgram.compile` on the JVM to
compile a script, or `StepProgram.compileModule(module, source, entry)` to select
a named function in a single file. For a module with imports, call
`ModuleBundle.load(root, file, Map.of())` and pass the result to
`StepProgram.compileModule(bundle, entry)`. Use the same compiler build as the library.
Load the bytecode once per isolate with `relang_load`, then call `relang_step`
with a serialized `StepRequest` for each transition.

If the compiler identity differs, `relang_load` returns −1 and `relang_last_error`
reports `IncompatibleCode: compiled build changed`. Even a core fix can change
this identity while the runtime version stays the same. For new starts, recompile
with the matching compiler. For suspended executions, restore the original
library and compiled module together.

| Input | Runner responsibility |
| --- | --- |
| Start | Assign a unique execution ID, supply the clock and pass positional `LocalValue` arguments |
| Completion | Supply the latest state and one result or failure with its operation ID |
| Resume | Run a ready start or checkpoint. A pending wait, host blocker or closed owner stays unchanged. |
| Cancel | Close an active execution and persist pending cancellation requests together. |
| Set blockers | Replace host blockers without entering workflow code. Clearing a resource limit requires profile migration, unavailable in this step host. |

Set `defer_start` to persist a checked start before executing it. Initial
`blockers` can include `InvalidPolicy` and `ResourceLimit`.

A single response can contain multiple commands. Persist them with the new state before
running effects. Use operation IDs as idempotency keys and serialize updates to each
execution. Send completions individually, even when two effects finish together.

The step compiler supports `dispatch(action, argument)`. For `request`, `timer`,
signals or joining and racing awaitables, use the worker. See the
[C ABI](https://github.com/geomagilles/relang/blob/specs/relang-native/README.md#shared-library)
and [runner prototype](https://github.com/geomagilles/relang/blob/specs/experiments/native-runtime/README.md).
