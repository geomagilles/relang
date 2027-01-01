# ReLang Native

Build the `relang` interpreter and `librelang` with its independent step and managed APIs.

The [Python wheel](../relang-python/README.md) packages the production library with both APIs.

## Overview

This module uses GraalVM Native Image to compile the ReLang interpreter into a standalone native executable. The resulting binary:

- Starts in ~10ms (vs ~500ms for JVM)
- Has lower memory footprint
- Requires no JVM installation
- Is fully self-contained (~40-60MB)

## Prerequisites

Use [GraalVM Community 25.6.5.1 with Native Image](../CONTRIBUTING.md#prerequisites) to match the project's Truffle libraries.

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
For [list collection](../conformance/events/positional-await/program.re),
deliver one reply per distinct command. A repeated handle produces a
result at each position. Failures stay in the list. An active collection
reserves two additional nesting levels per path, so a flat step join in
the list allows up to 47 scalar operands.

For a [join](../conformance/events/direct-join/program.re), correlate each
reply with a dispatch ID. The awaited join has a separate ID and emits
no command. Preserve the whole StepState including its composite ledger.
For a [race](../conformance/events/direct-race/program.re), deliver the
losing reply too. Another pending join can still need that command.
A direct step join allows up to 48 flat scalar operands. Each enclosing
product pair reduces the depth available for a structured reply by two.

For a [timer](../relang-docs/topics/reference-step.md#delivering-a-timer),
commit `timers` and `withdrawn_timer_ids` with the state. Deliver one
`timer_fired` event at a time, keeping `fired_at` separate from the event
clock in `now_millis`. Preserve `settled_timer` alongside a terminal panic
if the firing settled before the panic.

For a [compiled signal](../relang-docs/topics/reference-step.md#delivering-a-signal),
commit `StepState.signals` and `StepState.receives` before acknowledging
`accepted_signal_id`. Send a separate `signal_matched` event for one
eligible pair. Preserve `settled_signal` on a panic without replacement
state. Managed ABI 3 still rejects `receive`.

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
The first ABI check or handle operation claims the owner thread for both interfaces.
Check the ABI on the thread that will perform every operation through teardown.

| C entry point | Contract |
|---|---|
| `relang_abi_version(thread)` | Returns 3 on the owner thread and −1 on another thread. Check this before calling the runtime. |
| `relang_runtime_version(thread, output, capacity)` | Returns the length of the UTF-8 runtime version and writes the bytes when the buffer fits, without a trailing NUL. |
| `relang_runtime_semantics(thread, output, capacity)` | Reads the library's compiler and language build identity using the same UTF-8 buffer convention as `relang_runtime_version`. |
| `relang_validate(thread, handle, input, length)` | Check a serialized `StepState` against the loaded module. Returns 0 on success or a negative code below. No event, commands or replacement state. |
| `relang_load(thread, bytes, length)` | Load trusted `.rbc` bytes from the same compiler build as the library. Returns a positive isolate-local handle or −1 on error. A build mismatch sets `relang_last_error` to `IncompatibleCode: compiled build changed`. |
| `relang_step(thread, handle, input, length, output, capacity)` | Pass an RLS3-framed [StepRequest](../relang-core/src/main/proto/step.proto) and receive a StepResponse. Returns the response length or one of the negative codes below. |
| `relang_step_result(thread, handle, output, capacity)` | Read the last framed response again without evaluating the event. |
| `relang_last_error(thread, output, capacity)` | Returns the length of the UTF-8 message for the last `relang_load`, `relang_validate` or `relang_step` and writes it when the buffer fits, without a trailing NUL. The length is 0 after a success. |
| `relang_unload(thread, handle)` | Release the module. Returns 0 on success or −1 for an unknown handle. |

| Step or validation code | Meaning | What the host can do |
|---|---|---|
| −1 | Unknown module handle or wrong thread | Return to the owner thread. Only reload a missing module there |
| −2 | Malformed request, or an event that does not fit the state | Correct the request |
| −3 | The state belongs to another module | Load the module named in the state |
| −4 | Runtime fault | Quarantine the input and retain its original event identity |
| −6 | The request or the next state exceeds its size limit | Preserve the original input and evidence |
| −7 | Internal error, such as exhausted memory | Recover in a fresh isolate |
| −8 | Transport limit | Retain the input and quarantine the execution |

A change under `relang-core/src/main` can change the compiler identity even
when the runtime version and module format stay the same. For new executions,
recompile with the library's matching compiler. For suspended executions,
restore the original library and module together.

An unknown operation or conflicting completion produces a positive-length frame with
`event_refused=REJECTED_COMPLETION`. A negative return clears the buffered response.
The maximum supported step snapshot budget is 16 MiB.

A rejected step returns no state. Keep the previous one. Resolve both validation and
semantics symbols when loading the library. Require ABI 3 and a matching build. A runtime missing either symbol cannot qualify a restore.
Before sending any saved command, check its execution's build and binding identity
and call `relang_validate`. The JVM equivalent is `StepProgram.validate(state)`.
Validation checks the module, saved position, handle table, stack and terminal
values without resuming the program. It can return −1, −2, −3, −6 or −7.

The caller owns both buffers. A null or short output buffer returns the required length without writing.
Read the buffered result with `relang_step_result` before the next step. Frame both protobuf
messages with ASCII `RLS3` and a four-byte big-endian payload length. Include the integer
profile and control revision on every request. On a resource suspension retain the prior
checkpoint and event. A panic closes the execution even if only `terminal_panic` and the
ordered settlements fit. See [the commit rules](../development/decisions/010-panic-record.md).
Keep the handle for multiple executions and events. After a restart, select the compatible runtime first,
then load the original module and supply the saved state with the next event. Tear down the isolate before
releasing the library.

A step host must supply the [locked attempt projection](../relang-docs/topics/reference-state-format.md#reconciliation-state)
on every event affected by an uncertain send. Send sorted, unique
`uncertain_operation_ids` and preserve `reconciliation_ready` on restart.
Deploy matching protobuf bindings, runtime, journal and program together.

The earlier experimental integer `relang_step` has moved to the benchmark-only `relang_step_long`.
Rebuild callers against the generated header and recompile programs. The old prototype snapshots and
modules have a different format. See the [Java 25 runner and interoperability checks](../experiments/native-runtime/README.md).

### Managed runner

Use the same generated `librelang.h`, isolate and owner thread for both APIs.
The step API above runs compiled modules without a store. The managed API runs
a ReLang script with a local protobuf checkpoint, its `.inbox` journal, its `.blobs` directory and a
sibling lock. [Core](../relang-core/README.md) and [runner](../relang-runner/README.md)
remain separate Gradle modules. Only the runner depends on core.

Build and run the [standalone C client](src/test/c/runner.c) and the
[process restart checks](src/test/c/recovery.py) with
`./gradlew :relang-native:managedRunnerTest`. This requires a C11 compiler and
Python 3 for the test controller. The client itself needs the shared library
and no JVM installation. Script input supports requests and timers. A script containing
`receive` fails at open because this ABI cannot deliver signals. Ship the production library from `stepLibrary`.
The separate crash and incompatible builds are test fixtures.

1. Check both ABI versions for 3, the runtime version and the expected semantics.
   Pass an existing parent directory and a fresh file name for each execution.
   Keep the same source, bindings identity and entire store on recovery.
2. Call `relang_runner_open(thread, input, length)` with a UTF-8 JSON object
   containing `abi`, `semantics`, `source`, `bindings`, `integerProfile` and `path`. Retain the
   positive 64-bit handle until `relang_runner_close(thread, handle)`.
   Closing releases the handle. Use the cancel operation to stop an execution.
3. For each operation call `relang_runner_call(thread, handle, input, length)`
   **once**. Send `{"op":"start"}` for fresh work or `{"op":"status"}` to inspect
   saved work. Copy the returned execution ID and revision into every mutation.
   See the [ABI 3 map contract](../development/decisions/011-immutable-map-snapshots.md).
4. On success (zero), read `relang_runner_result(thread, handle, NULL, 0)`,
   allocate the returned number of bytes, then read the result again into
   that buffer. Reads are repeatable until the next call on that handle or
   close. No terminating NUL is included. A short buffer receives no bytes.
   A negative code reports failure. Read `relang_runner_last_error(thread, output, capacity)`
   on the same thread. Check status after an indeterminate commit.
5. Pick one outstanding request and poll with its operation ID. Invoke the
   provider only for newly returned `work`. Check the deadline again immediately
   before sending. If expired, withhold the send and reconcile the attempt.
   Pass its command key to a provider
   that can deduplicate attempts. Report success with the encoded value or
   failure with a definitive error. Include the operation ID, attempt ID,
   command key and evidence. A timeout or interrupted network call leaves
   the outcome uncertain. Reconcile using the recorded receipt, or fence
   delayed sends and obtain proof that the action had no effect before retry.
   A new attempt retains the original command key.

Check `nextWakeAt` for the earliest eligible deadline in UTC milliseconds.
Use it to schedule a wake-up and refresh it after each call. Reading status
never fires a timer. When a timer becomes due, call `resume` with
the current execution ID and revision to deliver one due event. A request
that expires before polling also needs `resume`, even when it survives a
completed owner. Do not retry an expired poll. An attempt with an uncertain
outcome requires evidence before the deadline can settle it.
Other timers can still win a pending race while that attempt is uncertain.
Keep scheduling the reported wake-up during reconciliation.

A managed success value can nest up to 96 protobuf messages (48 lists around
a scalar). Each pending join reserves two messages per product pair
above the reply, including after a successful owner returns. A three-way
join reserves four levels for the first two children and two for the last.
An active list collection reserves two further levels per path. This leaves
room for 47 nested lists around a scalar, or 46 through one pair.
Deeper replies return −2 before admission. If guest code wraps a
valid value into an unreadable checkpoint, the runner returns −6 before
replacing the checkpoint with that result. Inspect status for a retained
receipt and recovery action. No speculative commands are published.

If `start` returns −6, copy the script diagnostic from `relang_runner_last_error`
before calling `status`, which replaces it. If status returns −4 with “No execution”,
the failed start saved no execution and issued no work. Report the original
script error to the caller. Do not retry the same script unchanged.

After an interruption or error −6 (guest execution failed), check status.
A receipt may already have committed. Never repeat an external action on
the strength of an error code. Use the optional `recovery` field first.

| Recovery | Next call |
| --- | --- |
| `START` | Repeat start with the same configuration to replay the admitted start. |
| `RESUME` | Resume the admitted event or ready continuation at the reported revision. |
| `CANCEL` | The input is parked. Cancel to close the execution. A parked input requires operator action. |

An identical confirmation at the current revision is idempotent.
A stale revision or conflicting receipt is rejected.
Handle numbers are local to the isolate. Never transfer them across processes
or use them to authorize callers.

The [C process driver](src/test/c/journal.c) makes one call per process.
The [queued fixture](../conformance/events/queued/scenario.json) exercises
both reply orders. Three logical commands yield 705 in either order.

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

For [spawned functions](../relang-docs/topics/reference-step.md#starting-a-child),
use the compiled step API. The embedding host must serialize child
creation with cancellation, persist child checkpoints and report terminal
outcomes. For [child deadlines](../relang-docs/topics/reference-step.md#delivering-a-child-deadline)
supply `child_timeouts`, deliver a Tick and recover cancellation requests
even for settled spawns. Managed ABI 3 rejects spawn operations.

## Usage

```bash
# Run a program
./relang-native/build/native/nativeCompile/relang program.re

# Start and inspect a managed run
bin=./relang-native/build/native/nativeCompile/relang
"$bin" program.re --input start.json --state-out state.json --trace
"$bin" --inspect-state state.json

# Deliver the next event after suspension
"$bin" program.re --state-in state.json --event event.json --state-out state.json

# Start REPL
./relang-native/build/native/nativeCompile/relang

# Show help
./relang-native/build/native/nativeCompile/relang --help
```

The interpreter uses the [managed runner](../relang-runner/README.md). Keep
`state.json`, `state.json.inbox` and `state.json.blobs` together. Resume with the same build, source
and bindings. Supply [one event](../relang-docs/topics/reference-cli.md#managed-events)
per managed invocation. Use the [timer walkthrough](../relang-docs/topics/howto-suspend-resume.md)
to construct the input files. Loading a checkpoint without an event is an error. The [managed library API](#managed-runner) uses the same runner. The step API
leaves persistence to its host.

### Command-Line Options

```
Usage: relang [options] [file.re]

Options:
  --input <json|file>   Start a managed execution (requires --state-out)
  --event <json|file>   Deliver one event (requires --state-in and --state-out)
  --state-in <file>     Load state for the supplied event
  --state-out <file>    Save the store on suspension or completion
  --state-format <fmt>  State format: json (default) | protobuf
  --inspect-state <file>  Read a managed checkpoint without advancing it
  --trace               Trace managed transitions to stderr
  --inspect             Enable Chrome DevTools debugger
  --inspect.port <n>    Inspector port (default 4711, use 0 for a free port)
  --help, -h            Show help

Exit codes:
  0   Program completed successfully
  1   Runtime or parse error
  75  Execution suspended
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
Check that the checkpoint path, its matching `state.json.inbox` journal and `state.json.blobs` directory are available.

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
