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
method passes the same RLS3 frames as `StepWire.step(program, input)`. Read a buffered response with `relang_step_result` if the initial buffer was too small.

[CheckEvents](tests/CheckEvents.java) drives [two fetch actions and a store](examples/events.re).
It compares each JVM and native response byte for byte, delivers the second result first,
checks duplicate and conflicting replies and the code of each rejection, evicts the module, and resumes Java state in a new native handle.
The test supplies synthetic replies. A real runner owns persistence, publication, retries and action execution.

## Reference runner

From the repository root, run `./gradlew :relang-native:runnerTest` to build the host and execute
all event and restart checks. Use the same GraalVM 25 installation for `JAVA_HOME` and
`GRAALVM_HOME`. On Linux and macOS the following example starts the
[queued event scenario](../../conformance/events/queued/program.re) in a fresh store. Each
invocation opens the same store, reads the committed response and exits after at most one step.

```sh
cd experiments/native-runtime
store=$(mktemp -d)
library=$(find ../../relang-native/build/native/stepLibrary -name 'librelang.*' \
    \( -name '*.dylib' -o -name '*.so' \))
reference_runner() {
    "$JAVA_HOME/bin/java" --enable-native-access=ALL-UNNAMED -cp "build/runner:$(cat build/cp)" \
        ReferenceRunner "$store" demo "$@"
}
reference_runner start ../../conformance/events/queued/program.re "$library"
reference_runner status
reference_runner next
reference_runner next
reference_runner next
```

The output is a Protobuf text `StepResponse`. Each `echo` command returns its argument, and
`fail` takes a string and returns a ReLang failure with that message. The host can safely
recompute these pure replies from committed commands after a crash. It delivers the first
ready reply, or the one selected by `next OPERATION_ID`, then commits its removal with the
new state and commands. The example returns 705 in either [delivery order](../../conformance/events/queued/scenario.json).
`-Drelang.nowMillis=0` on the Java command line fixes the clock for repeatable tests.

For a typed GET, use a fresh store and the [fetch module](../../examples/bindings/fetch.relang)
with its [HTTP binding](../../examples/bindings/http.relang). These commands reuse the
`reference_runner` function and library path above.

```sh
store=$(mktemp -d)
reference_runner start ../../examples/bindings/fetch.relang "$library" \
    ../../examples/bindings fetch.load '["https://example.test/ok"]'
reference_runner describe
reference_runner next
reference_runner next
```

The first `next` supplies the deterministic fixture response and commits the
`http.HttpResponse` with status 200, text `OK`, headers and the bytes of `hello`.
The second reads that result without another GET. The fixture never contacts a
server. A fresh run with `https://example.test/missing` returns `ActionFailed`
with `HttpStatus` (404), while `https://example.test/invalid` gives
`InvalidResponse`. A malformed URL produces `InvalidRequest` before dispatch.
At the captured deadline, `next` expires an unsent GET before calling the
handler. An interrupted external send instead requires [reconciliation](#reconcile-interrupted-sends).

Use `create` with the same arguments as `start` to commit a checked entry
before running any code. Use `describe` for a payload-free JSON summary.
Restrict `status` and the other raw command outputs to trusted callers.
Use `cancel` to close a running or suspended owner and fence sends. A late
reply can still settle work. Use `resume` for a ready start.
A pending wait or host blocker stays suspended. The Java API accepts initial
blockers in `create`. Call `setBlockers` to replace them after policy review.
Call `migrate` with an increased integer profile to revalidate resource limits.
Use `revalidatePolicy` for a rejected deployment deadline. Retrying preserves event identity
and emission time. A terminal panic fences all new work, including earlier unsent commands. Host blockers pause guest
steps and local handlers. Use `publish` to deliver already committed eligible
external commands and `enqueue` to keep replies until the host can process them. When no handler is available, `next` returns the
unchanged response. Selecting an unavailable operation while waiting fails without advancing.
After successful completion, `next` can still deliver a surviving command. A late reply
updates operation evidence while the result stays fixed. A failed result blocks new sends. Only use trusted libraries and local stores. This host provides no external
I/O, automatic retries or exactly-once delivery guarantee for real effects.

### Accept and match a signal

Use the helper above with the [approval entry](../../examples/signals/approval.relang).
After `describe`, paste the `operationId` of the waiting receive.

```bash
store=$(mktemp -d)
reference_runner create ../../examples/signals/approval.relang "$library" ../../examples/signals approval.decide '[]'
reference_runner signal approval-1 Approval '{"$type":"Approval","approved":true,"reviewer":"Sam"}'
reference_runner resume
reference_runner describe
read -r receive_id
reference_runner match approval-1 "$receive_id"
```

`signal SIGNAL_ID TYPE PAYLOAD_JSON` returns `accepted_signal_id` only after
the store has committed the typed message. Use the channel's qualified name
for linked declarations. The receiver's saved integer limits apply. An
invalid message leaves its ID available. A retry with the same ID, channel
and payload recovers the acknowledgement even after closure. Reusing an ID
with another payload or sending a new message to a closed owner fails.

`resume` starts this deferred execution. The early message stays buffered
until the explicit `match SIGNAL_ID OPERATION_ID`. That event selects the
oldest eligible message and the oldest pending receive on its channel.
The host saves the pair and event time before evaluation. Retry that pair
or call `next` after an interrupted match. Consumption and the resulting
workflow step commit together. Check `describe` again before the next match
because the caller can withdraw another receive. An unrelated uncertain
send can delay the winning continuation and prevent further matches while
new signals are still accepted.

This run ends with `approved`. A fresh run with `false` ends with
`declined`. Delivering the 24-hour timer first yields `escalated` and
withdraws the losing receive. The Java methods are
`WorkflowRunner.signal(id, signalId, type, value, nowMillis)` and
`WorkflowRunner.match(id, signalId, operationId, nowMillis)`.

### Deliver a timer

For `await timer(1m)`, the committed response lists an operation ID and an absolute UTC deadline
in `timers`. The external scheduler can rebuild its schedule from `describe` after restart.
The separate `firedTimers` list shows the deadline and firing time in resolution order.
Skip entries with `queued` set. Loading the execution and calling `next` with no queued event
leave a timer wait suspended even when overdue.

Run the [clock example](../../relang-docs/examples/time/step-clock.re) with the
shell helper above. At each prompt paste the new timer ID from `describe`.

```bash
store=$(mktemp -d)
JAVA_TOOL_OPTIONS=-Drelang.nowMillis=1000 reference_runner start ../../relang-docs/examples/time/step-clock.re "$library"
reference_runner describe
read -r operation_id
reference_runner fire "$operation_id" 62000 63000
reference_runner next
reference_runner describe
read -r operation_id
reference_runner fire "$operation_id" 64000 64000
reference_runner next
```

`fire` journals one `TimerFired` observation. The final argument defaults to the current UTC
millisecond. `next` consumes the oldest queued input. Here the first `await` returns the
timestamp at 62000 and `now()` reads 63000 in the resumed step. The second timer has
a deadline in the past. Its separate firing lets the program finish with `true`.
Duplicate observations for the same
operation and firing time preserve the original event. Early, conflicting and unknown firings
fail. Canceling the execution withdraws its outstanding registrations.

The provider outbox in `WorkflowRunner` rejects spawn operations,
including [timed children](../../relang-docs/topics/reference-step.md#delivering-a-child-deadline).
For [child executions](../../relang-docs/topics/reference-step.md#starting-a-child),
use the compiled step interface with a host that serializes creation
with cancellation and preserves both checkpoints.

## Resume across runtime upgrades

[WorkflowRunner](WorkflowRunner.java) runs several native libraries in one Java 25 process. Each library
has its own symbol lookup, isolate and module handles. The runner archives the exact library and module
bytes under their SHA-256 digests. It keeps runtime selection metadata outside the ReLang state.

Use the classes in `build/runner` with the classpath recorded in `build/cp` and enable native access
with `--enable-native-access=ALL-UNNAMED`. For example, start a workflow with a trusted library and module.

```java
try (var runner = new WorkflowRunner(store)) {
    runner.setDefaultRuntime(library010);
    var started = runner.start("order-123", module, 1000);
    // Repeat these loops on restart. The sender deduplicates by operation ID
    // and returns only after durable delivery.
    for (var delivery : runner.deliveries("order-123")) {
        if (delivery.eligible()) {
            runner.publish("order-123", delivery.command().getOperationId(), sender);
        }
    }
    // Include sends that returned before a previous process stopped.
    for (var delivery : runner.deliveries("order-123")) {
        if (delivery.publication() == com.relang.proto.RunnerProtos.Publication.SENT
                || delivery.publication() == com.relang.proto.RunnerProtos.Publication.SENDING
                   && delivery.resolved()) {
            runner.acknowledge("order-123", java.util.List.of(delivery.command()));
        }
    }
    runner.installRuntime(library011);
    runner.setDefaultRuntime(library020);
}
```

In another process, open the same directory and supply the worker's Protobuf `Completion`.

```java
try (var runner = new WorkflowRunner(store)) {
    var next = runner.complete("order-123", completion, 2000);
    // next.startedWith().version() is 0.1.0 and next.runtime().version() is 0.1.1.
}
```

- `setDefaultRuntime` installs the library and selects the line for new starts. `installRuntime` registers
  an additional build without changing the default. Both update the persistent catalog. Copying an
  arbitrary library into the directory does not install it.
- Starts and resumes select the highest installed [patch](../../relang-native/README.md#runtime-versions)
  with the same runtime generation, language compatibility family (`a.b`) and ABI.
  Before use, the selected library must report the exact expected language identity
  and accept the module and snapshot.
  Several compatible ReLang releases can share a family. Reinstalling an older patch cannot downgrade an execution.
  Two distinct binaries with the same version keep separate digests. A workflow stays on its exact
  binary until a strictly newer patch is available. The first registered digest for a patch
  stays the automatic upgrade target for older workflows. A same-label rebuild can be selected
  explicitly for new starts. Use a higher qualified patch to change the upgrade target.
- `complete` supplies an action result. `resume` runs a ready start. `read` returns the last
  saved response for inspection. Use `ready(id)` before invoking a handler. It checks
  the archived artifacts, binding manifest and continuation even for cached modules.
  Resumes require no default and never consult the original
  deployment paths. The selected runtime must accept the original bytecode and checkpoint. Missing
  or corrupt selected artifacts and rejected steps leave the previous record intact.
- Each response lists outstanding commands, including earlier steps. Check
  `deliveries(id)` for publication status, eligibility and resolution. A response
  can retain an ineligible command. Use `publish` to recheck immediately before a
  send. After a crash during publication, obtain evidence of the outcome before taking further action. A recorded send
  waits for acknowledgement. A verified completion also confirms an
  interrupted send, so acknowledge it without repeating the effect.
  Pass the original commands to `acknowledge` after
  durable delivery. Local echo evaluation never records an external send.
- Guest `task.cancel()` records the first request reason. The runner supplies
  `Control.withdrawable_operation_ids` for unsent commands without queued replies
  under the same journal revision. A local withdrawal records `ActionCanceled`
  and removes the command before publication. A send or queued receipt keeps
  its original operation ID for reconciliation. The reference host can expire
  surviving unsent commands on `next` after successful closure.
- Call `enqueue(id, completion, nowMillis)` to persist a reply without advancing.
  Use `enqueueTick(id, firedAt, emittedAt)` to record a clock observation.
  `processNext(id)` consumes the oldest queued event and commits the resulting
  state and command batch together. `next` drains one queued reply before local
  work. The direct `complete` and `resume` methods cannot bypass queued input.
  To correct an invalid first reply, call `correctNext(id, rejected, replacement)`.
  This checks the exact rejected event, confirms a deterministic refusal and
  commits its replacement at the original time. A valid reply cannot be replaced.
  The default echo handler checks successful replies against the entire original value at ingress. Hosts supplying
  custom actions must check their signatures before queuing early replies.
  Once an early reply has committed, its digest is immutable.
  [CheckJournal](tests/CheckJournal.java) crashes before and after the commit,
  restores in new JVMs and checks ordering, publication and writer fencing.
- [WorkflowStore](WorkflowStore.java) uses one local directory with an exclusive writer lock. It replaces
  each workflow pointer atomically. The pointer protects the manifest and immutable blobs,
  including both runtime identities, module digest, event times, diagnostics, state and commands. It syncs the file and its directory before returning, so a power loss cannot restore the older record.
  Use a trusted volume that supports atomic renames. Retain the whole directory across restarts.
  This prototype keeps all artifacts and uses one platform thread. The host still needs durable command
  delivery and deduplication.

`./check.sh events` runs [CheckVersions](tests/CheckVersions.java) across four JVMs, including an abrupt
exit before shutdown hooks and a reply redelivered before its command was published. The event build
uses the current runtime and two simulated releases with the same bytecode format, a newer patch and
a different language family. A separate library reports a different language
identity to test installation refusal and recovery on the original host. The benchmark build also tests two different binaries bearing the same version.

### Reconcile interrupted sends

Use `publishAttempt(id, key, (attemptId, command) -> ...)` when the provider
needs an attempt ID. The runner persists this ID before calling the sender.
The operation ID stays the same across attempts. A crash during a send
leaves `SENDING` and an `OutcomeUnknown` entry in `describe(id)`. A live
execution can record a winning timer while any operation remains uncertain.
Its caller stays paused until every unknown outcome clears. A delivery
acknowledgement alone cannot clear an interrupted attempt.

For each affected operation use the pinned adapter to verify the attempt,
operation, payload, key, binding and provider scope. Keep the original receipt
for redelivery. The runner checks identities and types. It trusts the adapter
to verify provider evidence.

- For a verified result call
  `confirm(id, attemptId, completion, receipt, nowMillis)`. Deliver the
  reserved result with `processNext(id)` in queue order. Identical redelivery
  preserves the first clock reading. Conflicts, re-signed results and old
  attempts cannot overwrite the decision. A valid oversized receipt remains
  queued across profile migration. A closed owner cannot run again.
- For authoritative proof of nonapplication, fence all delayed sends before
  calling `invalidate(id, key, fence, nowMillis, exhausted)`. Supply a
  `WorkflowRunner.Fence` with that attempt ID and the provider evidence.
  A negative lookup, missing receipt or elapsed deadline is insufficient.
  The runner chooses cancellation before timeout and timeout before exhausted
  policy. Supply the verified family failure in `exhausted` for an exhausted
  payment or HTTP action, or `null` otherwise. A remaining attempt can run only under the
  captured delay, deadline and budget. If the saved continuation is ready,
  call `resume` first so it can withdraw the command.

See [the restart tests](tests/CheckReference.java) and the
[reconciliation decision](../../development/decisions/022-reconciliation.md).

### Prototype format compatibility

The runner needs to recover the program and runtime after a process restart. Its local store is
separate from [worker snapshots](../../relang-core/README.md#durable-execution).

- A strict JSON record mismatch exposes `INVALID_RECORD_CAST` with
  `recordError` in the manifest. Reopening preserves the bounded field
  path, expected type and observed kind.
- `ReLang-step/20` modules record the compiler's language identity. Loading fails
  before the first start if it differs from the runtime identity. Modules bind the entire imported source closure, selected module, function, argument and result contracts and linked declarations to the artifact digest. They include source references and structured loops for the instrumented bytecode. The loader
  rejects earlier module formats before reading the instructions. Recompile source for new runs.
- [StepState](../../relang-core/src/main/proto/step.proto) binds the execution ID, operation counter, [random draw position](../../relang-docs/topics/reference-random.md)
  and checked start, continuation or terminal outcome to the module digest. Keep the original module for each execution.
  Its composite history preserves direct operand IDs, repetitions, the first
  failed join operand and the first successful race operand across restarts.
  Successes caused by the same reply tie in resolution order, so the leftmost
  direct operand wins. Other work stays eligible until explicit cancellation
  or unsuccessful owner closure. Only dispatches enter the outbox.
  For `await [a, a, b]`, the saved list and cursor preserve both positions
  for `a` without a second send. A reply for `b` can arrive first. The
  collection returns each success, failure or cancellation in input order.
- [`ReLang-runner/7`](../../development/decisions/011-immutable-map-snapshots.md) uses snapshot format 7 for typed maps and ordered pairs and stores
  the execution ID, original and last-used runtime identities, module digest,
  snapshot format, language identity, action signatures, code version and
  checksummed journal containing the response, inbox, publication status,
  attempts, evidence, writer and revision. Supply a stable versioned action manifest with
  `new WorkflowRunner(store, bindings)` when using custom handlers. A changed
  manifest requires a new execution. Recovery reports `IncompatibleCode` for
  missing artifacts and incompatible bindings, and `UnsupportedSnapshotFormat`
  for unknown envelope or snapshot versions. Each runtime identity includes the ABI, runtime version and library digest.
  The catalog tracks the highest patch separately for each ABI, generation, language family
  and exact language identity. Restoring a matching host still works when another host
  installed a higher patch with different semantics. An unknown execution has its own
  diagnostic. Internal native errors retain code `-7` for retry in a fresh isolate.

Use a fresh store for this prototype. Keep an earlier store and its matching binaries together if you
need to return to the previous build. There is no migration of suspended executions between module
formats. Reinstalling an older patch leaves the catalog unchanged. If a selected library is unavailable,
restore the archived bytes before resuming. [CheckVersions](tests/CheckVersions.java) exercises that
recovery path and verifies that failed attempts leave the execution unchanged.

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

In current primary runs, `state_wire_pct` measures only parsing and serializing the outer `StepState`
with `parseFrom` and `toByteArray`. The `step_and_checks_us` interval includes request assembly, conversion
between Protobuf and runtime values, guest execution, checkpoint capture and command validation.
The historical `codec_pct` included value conversion, so the two percentages are not directly comparable.

Each benchmark prints the path of a fresh results directory under `build/`. Raw CSV files use nanoseconds. The summaries use microseconds. The [stage comparison](results/comparison.csv), [phase medians](results/phases.csv) and [copy comparison](results/copy-comparison.csv) preserve the original measurements. The two programs use deterministic byte arrays. No HTTP server, broker or database is involved.

## Benchmark adapters

The benchmark variants add `relang_step_long` and `relang_step_bytes` to the shared library.
Both translate the single-wait [C driver](bodies.c) and [Java driver](BodyBench.java) inputs to the core step API.
They support the benchmark programs, which issue one named action per wait and return an integer. The price examples request a `quote` for the quantity and `tax` on the subtotal. The payload examples request a `body` and send numbered `advance` requests.
Tag 1 precedes a 36-byte operation ID and a serialized `StepState`. Tag 0 precedes the final big-endian signed 64-bit result.

[SnapshotHandles](../../relang-core/src/main/java/com/relang/bytecode/SnapshotHandles.java) collects outstanding operations
and handles reachable from saved frames, intermediate operands and other results. The [retained body](examples/retain.re)
stays in a function frame across waits. The [immediate consumer](examples/consume.re) returns its length before the next wait.

## Check recovery and measure the shared runtime

Run `./gradlew :relang-native:runnerTest` from the repository root for current
recovery checks. The [historical recovery matrix](qualification/README.md)
uses archived runner/1 builds. It cannot qualify runner/5. The [unified measurements](UNIFIED.md) cover
startup, module loading, body lifetime and 1,000 sequential events through the public
step ABI. The [compatibility RFC](../../specs/v0.1/contracts/10-runtime-compatibility.md)
defines the proposed release gate and rollback procedure.

## Named module starts

For a `.relang` file, pass the source root, qualified entry and a JSON array
after the library path. For example, use
`ReferenceRunner store job1 start src/orders.relang LIBRARY src orders.total '[42]'`.
The host compiles the selected function once. The start request carries
positional `LocalValue` arguments. Numeric tags must match exactly. A
rejected start publishes no execution or commands. Use `resume` or `next`
without arguments. The runner reloads the committed artifact by digest.

## Action admission

The [dispatch limit example](../../relang-docs/examples/step/dispatch-limit.re)
creates three handles and admits two actions. Publish only admitted work.
A free slot can admit a queued action after restart or successful closure.
An uncertain attempt still owns its slot. See the [recovery contract](../../development/decisions/039-dispatch-limits.md).
