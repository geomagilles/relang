# ReLang Native

Native image build configuration for the `relang` interpreter.

## Overview

This module uses GraalVM Native Image to compile the ReLang interpreter into a standalone native executable. The resulting binary:

- Starts in ~10ms (vs ~500ms for JVM)
- Has lower memory footprint
- Requires no JVM installation
- Is fully self-contained (~40-60MB)

## Prerequisites

Use [GraalVM Community 25.6.5.1 with Native Image](../README.md#prerequisites) to match the project's Truffle libraries.

## Building

```bash
# Build native interpreter
./gradlew :relang-native:nativeCompile

# Output location
ls -la relang-native/build/native/nativeCompile/relang
```

Build time depends on hardware. Run `./gradlew :relang-native:nativeInterpreterTest`
for interpreter tests or `./gradlew verifyNative` for the whole native suite.

Run `relang --step request.pb program.re > response.pb` with a binary
`StepRequest` for [one event per process](../relang-docs/topics/reference-cli.md#one-event-per-process).
The interpreter returns the same state and command batch as the JVM step API.

## Shared library

To embed the [event-driven core](../relang-core/README.md#event-driven-execution) in a runner, set
`GRAALVM_HOME` to GraalVM Community 25.6.5.1 and build once from the repository root.

```sh
./gradlew :relang-native:stepLibrary
```

To verify the library through an external Java 25 process, set `JAVA_HOME` and `GRAALVM_HOME` to
the same GraalVM and run `./gradlew :relang-native:runnerTest`. This also tests the
[reference runner](../experiments/native-runtime/README.md#reference-runner) across process restarts.

The shared library and C headers appear under `relang-native/build/native/stepLibrary/`.
Create one GraalVM isolate per loaded library and use a single attached platform thread per isolate.
Resolve all symbols against the same library as its isolate, including the GraalVM entry points.

| C entry point | Contract |
|---|---|
| `relang_abi_version(thread)` | Returns 1 for the current C calling convention and step protocol. Check this before calling the runtime. |
| `relang_runtime_version(thread, output, capacity)` | Returns the length of the UTF-8 runtime version and writes the bytes when the buffer fits, without a trailing NUL. |
| `relang_runtime_semantics(thread, output, capacity)` | Reads the library's compiler and language build identity using the same UTF-8 buffer convention as `relang_runtime_version`. |
| `relang_validate(thread, handle, input, length)` | Check a serialized `StepState` against the loaded module. Returns 0 on success or a negative code below. No event, commands or replacement state. |
| `relang_load(thread, bytes, length)` | Load trusted `.rbc` bytes from the same compiler build as the library. Returns a positive isolate-local handle or −1 on error. A build mismatch sets `relang_last_error` to `IncompatibleCode: compiled build changed`. |
| `relang_step(thread, handle, input, length, output, capacity)` | Pass a [StepRequest](../relang-core/src/main/proto/step.proto) and receive a StepResponse. Returns the response length or one of the negative codes below. |
| `relang_last_error(thread, output, capacity)` | Returns the length of the UTF-8 message for the last `relang_load`, `relang_validate` or `relang_step` and writes it when the buffer fits, without a trailing NUL. The length is 0 after a success. |
| `relang_unload(thread, handle)` | Release the module. Returns 0 on success or −1 for an unknown handle. |

| Step or validation code | Meaning | What the host can do |
|---|---|---|
| −1 | Unknown module handle | Load the module again |
| −2 | Malformed request, or an event that does not fit the state | Correct the request |
| −3 | The state belongs to another module | Load the module named in the state |
| −4 | The program raised an error | The same request fails again. Report the workflow as failed |
| −5 | The completed operation is unknown or already has a different result | Discard the reply |
| −6 | The request or the next state exceeds its size limit | Send a smaller reply or a failure |
| −7 | Internal error, such as exhausted memory | Retry in a fresh isolate |

A change under `relang-core/src/main` can change the compiler identity even
when the runtime version and module format stay the same. For new executions,
recompile with the library's matching compiler. For suspended executions,
restore the original library and module together.

A rejected step returns no state. Keep the previous one. Resolve both validation and
semantics symbols when loading the library. These additions preserve the ABI 1
calling convention. A runtime missing either symbol cannot qualify a restore.
Before sending any saved command, check its execution's build and binding identity
and call `relang_validate`. The JVM equivalent is `StepProgram.validate(state)`.
Validation checks the module, saved position, handle table, stack and terminal
values without resuming the program. It can return −1, −2, −3, −6 or −7.

The caller owns both buffers. A null or short output buffer returns the required length without writing.
Retry with the same input and sufficient capacity. Each module and each `StepState` is limited to 16 MiB, and each request to 32 MiB.
Keep the handle for multiple executions and events. After a restart, select the compatible runtime first,
then load the original module and supply the saved state with the next event. Tear down the isolate before
releasing the library.

The earlier experimental integer `relang_step` has moved to the benchmark-only `relang_step_long`.
Rebuild callers against the generated header and recompile programs. The old prototype snapshots and
modules have a different format. See the [Java 25 runner and interoperability checks](../experiments/native-runtime/README.md).

### Runtime versions

The runtime version is set in [gradle.properties](../gradle.properties). A build can override it with
`-PrelangRuntimeVersion=0.1.1`. Native Image embeds the value at build time. The Gradle artifact version,
native ABI and module format each have their own version.

| Component of `a.b.c` | When to increment |
|---|---|
| `a` | A new runtime generation, for example when the runtime can no longer read the previous snapshot or module format |
| `b` | A new ReLang language compatibility family, when a language change breaks compatibility with the preceding family |
| `c` | An internal fix that retains the same language identity and can load the same modules and resume earlier checkpoints on the same `a.b` line under the existing language contract |

For example, if ReLang language releases `0.1` through `0.8` share execution semantics, a single family
`b = 1` could cover all eight. A compatible language release keeps the same family. If ReLang `0.9`
introduced incompatible semantics, its first runtime could be `0.2.0`. This example illustrates the
numbering convention. The compiler determines which source features a particular build supports.

The current runtime is `0.1.0`. Keep `a = 0` until the decision to enter production. Reset the patch
number when starting a new language family. During this experimental period, keep incompatible runtime
format experiments out of the installed patch catalog.

The [prototype runner](../experiments/native-runtime/README.md#resume-across-runtime-upgrades) checks the
selected patch's embedded semantics against the original build before recovery.
The saved format and linked host bindings must also match. Publishing a patch therefore commits to
compatibility with suspended workflows, including how they interpret saved values and dispatch actions.
The original module digest stays fixed.

## Usage

```bash
# Run a program
./relang-native/build/native/nativeCompile/relang program.re

# Run with checkpointing
./relang-native/build/native/nativeCompile/relang program.re --state-out state.json

# Resume from checkpoint
./relang-native/build/native/nativeCompile/relang program.re --state-in state.json

# Start REPL
./relang-native/build/native/nativeCompile/relang

# Show help
./relang-native/build/native/nativeCompile/relang --help
```

The interpreter uses the [managed runner](../relang-runner/README.md). Keep
`state.json` and `state.json.inbox` together. Resume with the same build, source
and bindings. Add `--state-out state.json` to the resume command to save progress
or replay a pending event. The separate native step library depends on core and
leaves persistence to its host.

### Command-Line Options

```
Usage: relang [options] [file.re]

Options:
  --state-in <file>     Verify the checkpoint and its .inbox journal
  --state-out <file>    Save both files on suspension or completion
  --state-format <fmt>  State format: json (default) | protobuf
  --inspect             Enable Chrome DevTools debugger
  --inspect.port <n>    Inspector port (default 4711, use 0 for a free port)
  --help, -h            Show help

Exit codes:
  0   Program completed successfully
  1   Runtime or parse error
  75  Suspended at checkpoint
```

## Build Configuration

### Gradle Configuration

```gradle
plugins {
    id 'java'
    alias(libs.plugins.graalvm.native)
}

dependencies {
    implementation project(':relang-runner')
}

graalvmNative {
    binaries {
        main {
            imageName = 'relang'
            mainClass = 'com.relang.ReLangLauncher'
            buildArgs.addAll([
                '-H:+ReportExceptionStackTraces',
                '--initialize-at-build-time=com.relang',
                '--initialize-at-build-time=org.antlr.v4.runtime',
                '--initialize-at-build-time=com.google.gson',
                '--initialize-at-build-time=com.google.protobuf'
            ])
        }
    }
}
```

### Reflection Configuration

Native Image requires explicit reflection configuration. The following classes are registered in `src/main/resources/META-INF/native-image/reflect-config.json`:

- `com.relang.nodes.SuspendedResult`
- `com.relang.nodes.ResumableState`
- `com.relang.nodes.ResumableState$FrameState`
- `com.relang.nodes.StateCodeMismatchException`

## Performance Characteristics

| Property | Value |
|----------|-------|
| Binary size | ~40-60 MB |
| Startup time | ~10-50ms |
| Memory usage | Lower than JVM |
| JIT compilation | Disabled (AOT only) |
| Peak performance | Slightly lower than JVM with JIT |

## Trade-offs

### Advantages

- **Fast startup**: No JVM warmup required
- **Lower memory**: No JIT compiler overhead at runtime
- **Self-contained**: Single binary, no JRE needed
- **Easy distribution**: Just copy the binary

### Disadvantages

- **Build time**: Native compilation takes 1-2 minutes
- **Peak performance**: AOT compilation can't optimize as aggressively as JIT
- **Debugging**: More limited than JVM mode
- **Platform-specific**: Must build separately for each target platform

## Troubleshooting

### Build Failures

**Missing native-image:**
```
Error: Cannot find native-image executable
```
Solution: Install the [GraalVM version listed in the prerequisites](#prerequisites), which includes `native-image`, then set `GRAALVM_HOME` or add its `bin` directory to `PATH`.

**Reflection errors:**
```
Error: Class X has not been registered for reflection
```
Solution: Add the class to `reflect-config.json`.

**Out of memory:**
```
Error: OutOfMemoryError during native-image build
```
Solution: Increase heap with `-J-Xmx8g` in buildArgs.

### Runtime Issues

**State file not found:**
```
Error: Cannot read state file: state.json
```
Check that the checkpoint path and its matching `state.json.inbox` journal are available.

**Source code mismatch:**
```
Error: Source code has changed since suspension
```
Solution: The source must be identical between suspend and resume.

## Distribution

The native binary can be distributed as:

1. **Standalone executable** - Just copy the binary
2. **Archive** - tar.gz or zip with documentation
3. **Package manager** - Homebrew, apt, etc.

### Cross-Platform

Native Image builds for the current platform only. For multi-platform distribution:

```bash
# Build on each target platform
# macOS arm64
./gradlew :relang-native:nativeCompile

# Linux x86_64 (on Linux machine)
./gradlew :relang-native:nativeCompile

# Windows (on Windows machine)
./gradlew :relang-native:nativeCompile
```

Or use CI/CD with matrix builds.

## Supported Platforms

| Platform | Architecture | Status |
|----------|--------------|--------|
| Linux | x86_64 | Supported |
| Linux | aarch64 | Supported |
| macOS | x86_64 | Supported |
| macOS | aarch64 (Apple Silicon) | Supported |
| Windows | x86_64 | Supported |
