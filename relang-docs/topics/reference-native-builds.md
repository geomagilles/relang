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

Choose a new output path under an existing directory. The compiler refuses
to overwrite a file or symbolic link and rejects output names ending in `.re`
or `.relang`, regardless of case. If you rerun a command below, choose a fresh
name after `-o` and use that name when launching the new executable.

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

For a managed run of either build, supply [one JSON envelope](reference-cli.md#managed-events)
per invocation. Start with `--input start.json --state-out run.json`.
After a suspension, use `--event event.json --state-in run.json --state-out run.json`.
The native interpreter accepts the same options with a source file.
For a [timer](howto-suspend-resume.md) supply an explicit `TimerFired` event.
Add [`--trace`](reference-cli.md#tracing-a-saved-execution) to follow the
committed commands. To
[inspect a checkpoint](reference-cli.md#inspecting-a-checkpoint)
without resuming, use the interpreter with `relang --inspect-state run.json`.
One-event programs leave commits and tracing to the host.

## One-event programs

Use `relangc --step` to embed the checked step module. The resulting executable
requires [a binary event request](reference-cli.md#one-event-per-process) on
each invocation. With a start request in `request.rls3`, run the following
commands from the repository root.

```bash
relangc --step conformance/events/queued/program.re -o ./orders-step
./orders-step --step request.rls3 > response.rls3
```

The program emits one binary response and exits. A new process can handle
the next event without access to the original source tree.

## Shared library

```bash
./gradlew :relang-native:stepLibrary
```

The library and C headers appear under `relang-native/build/native/stepLibrary/`.
The library exports two APIs. The step API runs a compiled `.rbc` module. Use `StepProgram.compile` on the JVM to
compile a script, or `StepProgram.compileModule(module, source, entry)` to select
a named function in a single file. For a module with imports, call
`ModuleBundle.load(root, file, Map.of())` and pass the result to
`StepProgram.compileModule(bundle, entry)`. Use the same compiler build as the library.
Load the bytecode once per isolate with `relang_load`, then call `relang_step`
with an [RLS3-framed request](reference-cli.md#one-event-per-process) for each transition.
Supply the integer profile and live control projection. Read the framed response before the next call.

If the compiler identity differs, `relang_load` returns −1 and `relang_last_error`
reports `IncompatibleCode: compiled build changed`. Even a core fix can change
this identity while the runtime version stays the same. For new starts, recompile
with the matching compiler. For suspended executions, restore the original
library and compiled module together.

| Input | Runner responsibility |
| --- | --- |
| Start | Assign a unique execution ID, supply the clock and pass positional `LocalValue` arguments |
| Completion | Supply the latest state and one result or failure with its operation ID |
| Resume | Run a ready start or continuation. |
| TimerFired | Deliver one [timer firing](reference-step.md#delivering-a-timer) with its registered ID, observed firing time and event clock. |
| SignalAccepted | Store a typed message and commit the returned state before acknowledging it. |
| SignalMatched | Deliver [one eligible pair](reference-step.md#delivering-a-signal) by signal ID and receive operation ID. |
| ChildReported | Report the saved [child outcome](reference-step.md#starting-a-child) by operation ID. |
| Tick | Settle eligible action and [child deadlines](reference-step.md#delivering-a-child-deadline). Timer registrations stay pending. |

Set `defer_start` to persist a checked start before executing it. The host commits
owner cancellation and blockers separately. Direct step requests carrying either are rejected.
To propagate a committed parent cancellation to a child, send the child's
state with the `cancel` event and `canceled_by_parent = true`. Save the
child outcome before reporting it to the parent.
For an individual action, the control projection can include
[proof that the command is still unsent](reference-step.md#withdrawing-a-command).

On each affected step, pass the locked
[uncertain operation IDs](reference-state-format.md#reconciliation-state)
in the control projection. Persist `reconciliation_ready` with the returned
state even if the response emits no commands.

A single response can contain multiple commands. Persist them with the new state before
running effects. Use operation IDs as idempotency keys and serialize updates to each
execution. Send completions individually, even when two effects finish together.

The [step compiler](reference-step.md) supports `dispatch(action, argument)` and `bodySize(body)`. You can [join](reference-step.md#joining-commands)
or [race dispatches](reference-step.md#racing-commands) directly.
Both step and managed hosts accept `timer`. For `request`, use a managed worker. For signals use the step API or the JVM worker. See the
[C ABI](https://github.com/geomagilles/relang/blob/specs/relang-native/README.md#shared-library)
and [runner prototype](https://github.com/geomagilles/relang/blob/specs/experiments/native-runtime/README.md).

## Managed runner

Managed ABI 3 rejects spawn operations. To run children, use the
[compiled step interface](reference-step.md#starting-a-child) with a
store that serializes creation and cancellation.

Use the managed API in the same `librelang` build to execute a script with
a [file-backed journal](reference-state-format.md#managed-worker-journal).
It accepts timers and provider requests. ABI 3 rejects a script containing
`receive` at open because this interface cannot deliver signals.

1. Use one attached owner thread per isolate. Check both ABI versions for 3
   and verify runtime identity on that thread.
2. Call `relang_runner_open` with UTF-8 JSON containing `abi`, `semantics`,
   `source`, `bindings`, `integerProfile` and `path`. Use a fresh checkpoint
   path under an existing directory. Retain the positive handle.
3. Send `{"op":"start"}` once through `relang_runner_call` for new work.
   On restart, reopen with the original inputs and send `{"op":"status"}`.
4. On success, query the length with `relang_runner_result` using a null
   buffer and zero capacity, then read the bytes before the next call.
   To resize the buffer, repeat the read. Repeating the operation could
   change state twice. On error read `relang_runner_last_error`.
5. Use the returned execution ID and revision for updates. Call `resume`
   for a due timer. Reading status leaves timers unchanged. For requests,
   poll by operation ID and send only newly returned work. Reconcile
   uncertain effects before retrying.
6. Call `relang_runner_close` to release the handle. Closing leaves the
   stored execution available for later use.

See the [C client](https://github.com/geomagilles/relang/blob/main/relang-native/src/test/c/runner.c)
for buffer handling and the [managed API](https://github.com/geomagilles/relang/blob/main/relang-native/README.md#managed-runner)
for request settlement and error codes.

## Recovering a managed call

Suppose a provider accepted a request and the process stopped before it could
record the response. Reopen the store and call `status`. Use the latest execution
ID and revision. A stale revision means another call may have advanced the
execution. Read status again before deciding what remains to do.

On error −6, copy the guest diagnostic **before** calling `status` because
the next operation replaces the error. If a failed start has no execution
(−4), report the original error. Otherwise a receipt may already have committed.

Read `recovery` first. The runner reports `nextWakeAt` only when no recovery
action takes priority.

| `recovery` | Required operation |
| --- | --- |
| `START` | Replay the admitted start with the original configuration. |
| `RESUME` | Use `resume` to process the admitted event or ready continuation before polling. |
| `CANCEL` | The input is parked. ABI 3 cannot correct it. Review the error and use `cancel` to close the execution. |

### Scheduling the next call

`nextWakeAt` is the earliest eligible deadline in UTC milliseconds. Schedule a
wake-up, refreshing the deadline after each call. When due, use `resume` with
the current revision to deliver one event. If several deadlines are due, inspect
the new response before resuming again.

A request that expires **before polling** needs `resume`, even when it outlives
a successful owner. Repeating the expired poll cannot deliver the deadline.
After polling, send only newly returned `work`. Recheck the deadline just
before the send. If it has expired, withhold the send and account for the
recorded attempt.

### Settling an attempt

Use the operation ID, attempt ID, `commandKey` and `evidence` for the recorded
attempt. Give the provider the command key to deduplicate retries.

- For a receipt showing success, send `success` with the encoded value. For
  definitive provider failure, send `failure` with the recorded error.
- Use `reconcile` only with proof that no effect occurred and a guarantee
  that delayed sends cannot reach the provider. Both `noEffect` and `fenced`
  must be true. Any new attempt retains the command key.
- If the outcome is unknown, keep checking for a receipt. A deadline alone
  cannot settle this attempt. Continue servicing `nextWakeAt` because another
  timer can still win a race.

At the current revision, confirming the identical receipt and outcome again
is harmless. The runner rejects conflicting evidence. See [what persists
after guest failure](reference-recovery.md#choosing-what-to-commit).
