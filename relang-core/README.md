# ReLang Core

The core language implementation for ReLang, built on GraalVM's Truffle framework.

## Overview

This module contains:

- **ANTLR Grammar** (`ReLang.g4`) - Language syntax definition
- **Frontend** - Parses and type-checks source once
- **Bytecode DSL** - Emits Truffle operations and resume labels from a typed plan
- **Runtime** - Manages continuations, host bindings and durable operations
- **Resumability** - Checkpoint/resume state management
- **[Runner](../relang-runner/README.md)** - separate module for the CLI, REPL and durable worker

## Compound assignment

A statement such as `total += delta` reads a mutable local before evaluating
the right operand. Lowering retains the original read in the same operand
slots used by a binary expression. A simple update can use `UpdateLocal`.
A suspending operand saves both the local and the original read, even when
the operand changes the local. See the [recovery example](../conformance/durability/compound-assignment/program.re).

## Closed variants

`type Status = Pending | Paid` names a union of two independent records.
The [executable example](../conformance/types/sealed-variants/program.re) constructs
both records. A suspended union value retains its concrete record name.

[Typed match arms](../conformance/control/typed-match/program.re) select the
first matching pattern. The checker reports missing cases before execution.
The [restart example](../conformance/durability/typed-match/program.re)
keeps the original subject and its bindings across suspension.

## Handle types and identity

A timer has type `Awaitable<Timestamp, *Timestamp>`. An explicit
`*Timestamp` binding hides its source type while retaining its identity,
`id` and `createdAt`. Compare handles with `==` or `!=` to test whether
they represent the same operation. Compare individual handles inside
records or lists. See [keeping the source type](../relang-docs/topics/reference-awaitables.md#keeping-the-source-type)
and the [identity example](../relang-docs/examples/awaitables/identity.re).

For a primitive handle `h: Awaitable<T, *T>`, `wait h` yields `!*T`.
Use `await h` or `await (wait h)` to collect `!T`. Both prefixes evaluate
the operand once and pass through failed acquisition and absence.
A successful operation with absent data still selects the handle.
An explicit `*T` supports collection only. Keep the source visible to
select it. See [selection and collection](../relang-docs/examples/awaitables/selection.re).
For [list collection](../conformance/events/positional-await/program.re),
deliver one reply per distinct command. A repeated handle produces a
result at each position. Failures stay in the list. An active collection
reserves two additional nesting levels per path, so a flat step join in
the list allows up to 47 scalar operands.

For a join, `wait (a and b)` selects both original handles in operand
order. `await (a and b)` collects the values. A chain has one direct
edge per position. A nested group contributes its own handle.
[Try both shapes](../conformance/durability/direct-join/program.re).
The first failure decides the join without canceling its siblings.
In a [race](../conformance/events/direct-race/program.re), `wait (a or b)`
selects the original winning handle and `await (a or b)` collects its
value. All failures produce `OrFailed` with one cause per operand in
source order, including repeated positions. Keep the operands if you
need to inspect them later. Explicitly cancel unwanted work before
awaiting anything else. A loser can satisfy another wait in the meantime.

## Fallible values

`!Int` abbreviates `Int | Failure`. In `read() catch backup()`, evaluate
`read()` once. Run the backup only for a top-level failure. A successful
`none` skips the backup. A failure inside a list remains an element.
Successive fallbacks group from the left. A [suspended backup](../conformance/durability/lazy-catch/program.re)
resumes at its own wait with earlier operands intact.

`await a or b catch default` observes the combined handles before applying
the fallback. Group an await inside arithmetic as `x + (await h catch 0)`.
Use `await h catch return` to return the same failure from the enclosing
function. A [bound handler](../conformance/durability/bound-handler/program.re)
can inspect the failure after a second wait. In `await h!`
the postfix operator unwraps an optional handle before waiting.
Use `(await h catch return)!` to require a present optional reply.
The names `wait`, `await` and `catch` are reserved. The name `default` remains available.

## Optional values

Postfix `!` requires both `None` and a present alternative. It panics on
`none` and preserves all other values, including [a failure](../relang-docs/examples/failures/unwrap-result.re).

Read a field through `person?.name` and supply a lazy default with `??`.
The [optional example](../conformance/types/optional-navigation/program.re)
preserves zero and false. The [restart example](../conformance/durability/optional-navigation/program.re)
waits once in the lookup, once in the selected fallback and once after a presence guard.

At a suspension point, the checker supplies the known presence or absence of
optional bindings to the continuation validator. For example, replacing a
guarded integer with `none` fails validation before a resumed dispatch.
The saved frame still uses the existing slot keys and value format.

## Maps and JSON objects

A [list traversal](../conformance/collections/immediate-map/program.re) runs each
`map` body in order. [Step recovery](../conformance/events/immediate-map/program.re)
preserves the result prefix and enclosing variables across a suspended helper.
[Predicates](../conformance/collections/immediate-predicates/program.re) share
that traversal machinery. A [nested filter](../conformance/events/nested-predicates/program.re)
resumes an inner search without repeating earlier calls. `find`, `any` and
`all` stop at the decisive input.

A [reduction and key sort](../conformance/durability/fold-sort/program.re)
keeps the accumulator or completed keys in ordinary checkpoint locals.
Once all keys are available, the runtime stably sorts input positions
without invoking the selector again.

A [typed map](../conformance/collections/map-access/program.re) has integer or
string keys. A lookup returns an optional value. An absent receiver skips
the key in `m?[key]` and both arguments of `m?.put(key, value)`. The
[restart example](../conformance/durability/map-access/program.re) resumes
five times without repeating an operand. For a named entry, supply a map
as `{"keyKind":"INT","$map":[[1,"a"]]}` or `{"keyKind":"STRING","$map":[]}`.
The key kind is required even for empty maps.

Without map context a [string-key object](../conformance/collections/json-object/program.re)
produces Json, retaining integer precision and normalizing both signed zeros.

## List access

The [list example](../conformance/collections/list-access/program.re) covers
immutable append, negative indices and slices. Check bounds before narrowing
to a host index. Strict access records `LIST_BOUNDS` at the opening bracket.
Optional access skips selectors when the receiver is absent. Otherwise save
each evaluated operand, including a missing lower bound, across later waits.
The [restart example](../conformance/durability/list-access/program.re)
requires four waits and returns `0/7/30`.

## Building

```bash
# Build the module
./gradlew :relang-core:build

# Generate ANTLR parser from grammar
./gradlew :relang-core:generateGrammarSource

# Generate Protobuf classes
./gradlew :relang-core:generateProto

# Run tests
./gradlew :relang-core:test
```

## Running

Run these commands from the repository root. Start with the
[hello and order programs](../examples/).

```bash
./gradlew :relang-runner:installDist
bin=./relang-runner/build/install/relang-core/bin/relang-core
"$bin" examples/hello.re
```

Use the [checkpoint walkthrough](../README.md#checkpoint-and-resume) to send
Start to `examples/order.re`, inspect its pending timer at exit 75 and
deliver TimerFired in a new process. Run `"$bin"` without a file for the REPL. See the [CLI reference](../relang-docs/topics/reference-cli.md).

### Type aliases

[Record decoding](../conformance/types/record-decoding/program.re) supports
strict and optional casts from Json. Decoding uses the checked declaration
and preserves exact integer tokens across [restart](../conformance/durability/record-decoding/program.re).
A strict mismatch reports `INVALID_RECORD_CAST` at the operator. See
[decoding JSON records](../relang-docs/topics/reference-decoding.md).

[Structural equality](../conformance/types/equality/program.re) compares
normalized data types, including map entries regardless of insertion order.
The [restart case](../conformance/durability/equality/program.re) keeps raw
JSON decimals exact. Direct mixed numeric comparisons require an explicit
conversion. See [comparing values](../relang-docs/topics/reference-operators.md#comparing-values).

The checker expands aliases before comparing types. Each type expression
can expand to 4,096 nodes and 128 levels. Repeated occurrences count
separately before union normalization. Up to 128 alias declarations may
be resolving at once. Exceeding these implementation limits reports
`RL2020` during checking, including in the language server.

### Module arguments

Pass a positional JSON array to `--args`. For [the orders module](../examples/orders.relang),
run `"$bin" --entry orders.total --args '[4]' examples/orders.relang`. Integers such as `4`
supply `Int` and decimals such as `4.0` supply `Float`. Use JSON strings and booleans
directly, nested arrays for lists and `null` for `none`. Use these object shapes for
named records and values that need a type tag.

| ReLang value | JSON argument | Encoding |
| --- | --- | --- |
| Named record | `{"$type":"Box","field":3}` | Record name and declared fields |
| Product | `{"$type":"$product","value":[1,"two"]}` | Exactly two ordered components. Nest another tagged pair for a product component. |
| Unit | `{"$type":"$unit"}` | No value field |
| Duration | `{"$type":"$duration","value":1500}` | Integer milliseconds |
| Timestamp | `{"$type":"$timestamp","value":1700000000000}` | Integer milliseconds since the Unix epoch |
| Bytes | `{"$type":"$bytes","value":"AQI="}` | Base64 string |
| Json | `{"$type":"$json","value":"[1,2]"}` | JSON text in a string |

### Local bindings across a checkpoint

Use `var` for a local that receives a new value and `let` for a fixed
binding. A restored worker continues with the last assigned value.
The first increment runs once, before the wait. Deliver the timer firing to resume.

[Source](../examples/guides/saved-count.re)

```relang
var count = 40;
count = count + 1;
await timer(1s);
count = count + 1;
count
// After resume: 42
```

See [local bindings](../relang-docs/topics/reference-bindings.md)
for the scope and type rules.

### Debugging a program

The launcher prints a Chrome DevTools URL when you pass `--inspect`. Open the URL
to step through the source and inspect visible bindings. Use `--inspect.port 0`
to select a free local port. The default is 4711.

```sh
./gradlew :relang-runner:installDist
relang-runner/build/install/relang-core/bin/relang-core --inspect --inspect.port 0 program.re
```

The native launcher accepts `relang --inspect program.re`.
The debugger shows source-level bindings in the active lexical scope. Compiler
temporaries and shadowed names are hidden. You can attach on a subsequent
checkpoint resume, provided the build and source are unchanged.

To verify a live DevTools session on the JVM and native launchers, run this
optional check from the repository root with Node.js 22.4+ and the matching
GraalVM. It connects over loopback, steps over a nested call and reads the
resulting local variable on both launchers.

```sh
./gradlew :relang-runner:installDist :relang-native:nativeCompile
node relang-runner/src/test/js/inspect.mjs
```

## Event-driven execution

The JVM [ExecutionProtocol](src/main/java/com/relang/execution/ExecutionProtocol.java)
names one event, the resulting snapshot and newly issued commands.
[StepProtocol](src/main/java/com/relang/bytecode/StepProtocol.java) adapts a compiled program.
[ManagedProtocol](src/main/java/com/relang/nodes/ManagedProtocol.java) projects committed
worker transitions. Both entry points use [TransitionEngine](src/main/java/com/relang/nodes/TransitionEngine.java)
to decide whether guest execution may advance. A resolution propagates through
aliases and composite waits before the engine checks the awaited handle.
A timer that loses an `or` race stays registered while the owner is live.
An alias can await its own firing. Closure releases remaining local timers.
When reconciliation blocks an otherwise ready wait, the engine accepts
incoming signals and defers matching until the continuation runs or closes.
Resume can start a deferred entry. Closed executions, host blockers and
uncertain attempts prevent guest evaluation. A verified late reply can
still update the operation ledger.

| Input or output | Compiled adapter | Managed worker |
| --- | --- | --- |
| Start | StepRequest.start and positional LocalValue arguments. Module digest pins the entry. | SnapshotHeader carries entry, checked argument text, execution ID, creation time and binding. |
| Resume, Cancel, SetBlockers | One JVM adapter event with prior StepState. The RLS3 host commits cancellation and blockers separately. | Resume, cancel, suspend and revalidatePolicy calls. ResourceLimit remains sticky. |
| Completion | Operation ID and value with StepRequest.now_millis. Journal.inbox saves each reply's clock and order. | Local resolution only. |
| Confirmed, Invalidated, Withdrawn | Unsupported. The journal tracks publication, writer and revision outside the guest state. | OperationProto records attempts and evidence. Withdrawn removes the last unsent attempt and can enable a continuation. |
| TimerFired | StepRequest.timer_fired supplies the operation ID and observed firing time. | The host supplies the saved timer ID and observed firing time. |
| SignalAccepted, SignalMatched | Commit StepState.signals before acknowledging accepted_signal_id. Deliver one pair selected by StepProgram.nextSignal(state). | FIFO signal IDs and consumed_by. Acceptance and matching are separate events. |
| Child deadline | Set child_timeouts for new calls. Commit a winning Tick with the cancellation flag. | Deliver TimerFired by spawn ID. Save FunctionTimedOut and RequestCancellation together. |
| Spawn, ChildReported | Use [childStart](../relang-docs/topics/reference-step.md#starting-a-child) under the host's creation lock. Supply the saved child outcome in child_reported. | Commit the Spawn intent and capture the integer profile before admission. Report each outcome separately. |
| Dispatch | StepResponse.commands contains new work. StepState.operations retains history. The external host owns policy. | Requests carry the saved binding, deadline and attempt budget. |
| Registration, release and cancellation | StepResponse.timers and withdrawn_timer_ids update the schedule. StepState.timers retains history. StepState.receives tracks registrations and withdrawals. | Ordered handle changes identify new registrations and withdrawals. |

Use `h.cancel()` or `tasks.cancel()` to request cancellation of each distinct
pending primitive. The effective reason survives recovery. A local timer or
receive can be withdrawn immediately. To withdraw a prior unsent command,
provide sorted `withdrawable_operation_ids` under the journal lock only when
dispatch and a concurrent reply are impossible. Retain the identity and
evidence of an uncertain send until settlement.

Project only eligible new commands. A command withdrawn in its creation
step stays in the operation history and is absent from the returned batch.
Owner failure can leave pending commands in the batch. Check their
cancellation flags before publication.

Commit an Applied batch together. Keep a Rejected reply available for correction.
A verified verdict or sender proof of non-invocation can yield
EvidenceCommitted after guest failure. For Withdrawn, save the attempt
removal without storing a verdict. Reject a repeated withdrawal as stale
because its identity is gone. Report the guest error after saving the change. An identical confirmation
of the same attempt, receipt and value is a no-op, including after restart.
A conflicting confirmation cannot replace the original evidence.
A Blocked result distinguishes a retained
event from a consumed Start whose saved record can be resumed.

The engine enforces numeric input, integer magnitude and snapshot limits.
`Int.parse` counts the UTF-8 bytes of the entire input string before checking
its syntax. An invalid string within budget yields `none`. Parsing and
[safe arithmetic](../relang-docs/topics/reference-numbers.md#parsing-integers-and-safe-arithmetic)
can still exceed the magnitude limit. A safe operator evaluates each operand
once in source order, including a right operand that suspends after an absent left operand.
On a breach, the step response carries `resource_limit` with the kind, bound,
disposition and location when available. `StepState` stores only the blocker
names. A direct host must persist the diagnostic alongside the prior position
and any retained input. The managed runner stores those details in its manifest
and exposes them on inspection. Increasing one limit keeps unrelated holds active.
See [resource accounting and recovery](../development/decisions/007-arbitrary-integer-snapshots.md).

### Event time and delivery identities

The logical `Envelope` binds execution ID, event ID, first emission time in
UTC milliseconds and the typed input. `StepProtocol.step` passes that timestamp
as `now_millis`. Reuse it for the same event, even after restart or correction.
Set `self.createdAt` to the first emission time of Start, including for a
deferred root. A request received at 13:30 and emitted at 14:00 creates
the root at 14:00. Later events preserve that value.
A relative timer uses checked addition to the emission time. An absolute
deadline stays fixed. TimerFired carries the observed firing time separately.

Call `ExecutionProtocol.commands(envelope, result)` on the complete logical
result before routing. Each command keeps its zero-based position in the batch
for that execution and event. Its operation ID identifies the target through
retries and cancellation. A new cancellation has its own command key.

The runner reserves each execution ID permanently within its namespace.
Event IDs span all producers and event kinds within an execution. Persist
the identity and first emission time before evaluation. Keep the namespace
on failover and include it in provider keys when local IDs can overlap.
The [runner identity fixtures](src/test/java/com/relang/execution/RunnerIdentityTest.java)
model these requirements in memory.

Use the envelope overloads of `ManagedProtocol.project` and
`ManagedProtocol.guestError` to check execution ownership. Projection rejects a
root created at a different time from Start emission and new handles
created at a different time from their event.
The adapter checks observable snapshot data after the worker call. It cannot
recover an omitted event timestamp or verify every guest clock read.

| Boundary | Current representation and limit |
| --- | --- |
| Step | StepState.created_at holds creation time. StepRequest.now_millis is the guest clock. TimerFired.fired_at is the observed firing time. The reference journal retains both for queued firings. |
| Worker | SnapshotHeader holds creation and capture times. OperationProto carries absolute deadlines. The observed firing time is in the timer result or timeout metadata. The worker supplies one fixed emission timestamp to core per event. The sibling inbox retains the original envelope and receipt time. |
| Recovery | The [managed runner](../relang-runner/README.md) records consumption, command keys and acknowledgments. The reference step journal retains its own format. See the [063 journal amendment](../development/decisions/008-unified-execution.md#managed-journal-amendment-for-063). |

Core detects intermediate resource and deadline errors. The encoder detects
size exhaustion. The runner must record ResourceLimit for exhaustion and
InvalidPolicy for invalid deployment settings, and revalidate each independently.
Unknown provider outcomes require [runner reconciliation](../relang-docs/topics/reference-step.md#reconciling-lost-replies).
Project every uncertain pending operation ID into `Control.uncertain_operation_ids`
from the locked revision before each step, including the ID of an incoming
verdict. A tick skips these operations. The core retains a race winner and
marks a resolved wait with `StepState.reconciliation_ready` until the caller
runs or closes. Keep the attempt journal and step state together.
Budget and deployment enforcement beyond current support are modeled in fixtures.

The [queued examples](../conformance/events/queued/scenario.json) issue 7 and 5.
Only the reply to 7 issues 700. Both reply orders finish with 705. See
[the protocol tests](src/test/java/com/relang/execution/ExecutionProtocolTest.java)
and [RFC 008](../development/decisions/008-unified-execution.md).

For one event per process, run
`relang-core --step request.pb conformance/events/queued/program.re > response.pb`
from the repository root with a binary `StepRequest`. An accepted transition
returns exit code 0 and a binary `StepResponse`, even at suspension.
Commit state and commands together before dispatch. Preserve the previous
state on rejection. See [launcher options](../relang-docs/topics/reference-cli.md#one-event-per-process).

Use [StepProgram](src/main/java/com/relang/bytecode/StepProgram.java) to run checked bytecode under an external runner.
The normal CLI and polyglot backends keep their existing behavior. The step compiler adds
`dispatch(action, argument)` and the benchmark helper `bodySize(bytes)`.

For [typed payment actions](../relang-docs/topics/reference-operations.md#typed-payment-actions),
compile the [checkout entry](../examples/bindings/checkout.relang) with
its [payments module](../examples/bindings/payments.relang). Keep the
linked signatures with the module. Each [payment command](../relang-docs/topics/reference-step.md#payment-commands)
captures its binding version, attempt limit, delay and deadline. Check
`invalid_policy` before committing a step. Keep the original event for
revalidation after repair.

For [HTTP GET](../relang-docs/topics/reference-step.md#http-commands),
compile [fetch.relang](../examples/bindings/fetch.relang) and
[http.relang](../examples/bindings/http.relang) together. The command carries
the URL and binding version `http-v1`. A 2xx reply yields `http.HttpResponse`.
A final 404 belongs in `ActionFailed` with a typed `HttpStatus`.

[Source](../examples/guides/dispatch.re)

```relang
// Step script
let a = dispatch("load", 1);
let b = dispatch("load", 2);
let first = await a;
let second = await b;
first + second;
// Event: 123 start load(1) load(2) wait=0
// Event: 456 1=20 wait=0
// Event: 789 0=10 result=30
```

For a module, use `StepProgram.compileModule("orders", source, "orders.total")`.
For imports, use `ModuleBundle.load(root, file, Map.of())` and
`StepProgram.compileModule(bundle, "orders.total")`. Source files in the closure
are keyed by module name. A linked record or signal uses its declaring module,
for example `{"$type":"shop.items.Box","field":3}`, even through an alias.
The artifact includes the selected function, qualified declarations and exact
source texts with relative paths. Rebuilding with a changed dependency invalidates
the checkpoint before dispatch. Restore with the original artifact.

`ReLang-step/20` stores the compiler's language identity after the format tag.
A different runtime identity rejects the module before reading any instructions.
The [transfer contract](../development/decisions/013-transfer-contract.md)
also stores the linked declarations and the result type. A transmitted
record must have exactly the declared fields and value types. Even an empty
list of handles or an unused handle-bearing alternative makes a declared
payload invalid. Inline calls can still pass and return local handles.
For a matching module, supply
positional `LocalValue` arguments in `StepRequest.arguments` (field 6) on start only.
Encode `Int` as `long_value` when it fits, otherwise use minimal signed big-endian `big_integer_value`. Use a double for `Float`. The host checks the
signature and arguments before running defaults or producing commands. Subsequent
requests carry the returned state and omit the arguments.

For a script, compile once with `StepProgram.compile(source)` and save the returned `.rbc` bytes. Load them with
`var program = StepProgram.load(bytes)`. The JVM and [native library](../relang-native/README.md#shared-library)
both use RLS3 frames for [StepRequest](src/main/proto/step.proto) and `StepResponse`. Send the profile and control projection with each request.
Java also accepts the generated messages directly.

Both step and worker values represent each `A & B` as exactly two children.
Encode `(a & b & c)` as `((a & b) & c)`. The reference runner uses
`ReLang-runner/7` and `snapshotFormat` 7. Use ABI 3 with RLS3 frames. LocalValue field 18 carries the key type and ordered map entries.
See [ordered products](../development/decisions/012-ordered-products.md).

Keep `StepState` separate from [version 9 worker snapshots](#durable-execution). A step resumes
against the original module digest. The worker checks the source, compiler build, backend and host
bindings. The two formats cannot be exchanged. Use the worker for `request`.
The step compiler accepts joins and races on dispatch, timer and receive
handles, including mixed graphs. For [signals](../relang-docs/topics/reference-step.md#delivering-a-signal),
submit `signal_accepted` and `signal_matched` separately. Preserve the
receipts after closure. A ready caller blocked by an uncertain attempt
runs before any further match once the last uncertainty clears.
For [timers](../relang-docs/topics/reference-step.md#delivering-a-timer),
commit registrations with the checkpoint and schedule the absolute UTC
deadline once. A tick cannot fire a timer, even after its deadline.
[RFC 019](../development/decisions/019-positional-await.md) stores
the list of original handles and its cursor across suspensions. Restoring
the frame checks the observed prefix and current operation ID.
A [join](../conformance/events/direct-join/program.re) has its own awaited ID.
Deliver replies to the dispatched operations. An intermediate reply can
leave the same join pending. StepState field 14 retains the direct edges
and recorded decisions under [RFC 017](../development/decisions/017-step-composites.md)
and [RFC 018](../development/decisions/018-direct-races.md). A race
stores its winning child ID. A successful child and the composites
it resolves in the same transition share one order.
The step compiler rejects known joins deeper than 47 product pairs
(48 flat scalar operands). Dynamic joins reserve space before the current
batch is published. Structured replies must fit the remaining depth.
After startup, send one event per request. The host manages owner cancellation and blockers outside the framed step.
To propagate a committed parent cancellation to a child, send the child's
state with the `cancel` event and `canceled_by_parent = true`. Save the
child outcome before reporting it to the parent.
Boolean `and` and `or` on action results remain available.

```java
var start = program.step(StepRequest.newBuilder().setStart("job-1").setNowMillis(123).build());
var b = start.getCommands(1);
var early = program.step(StepRequest.newBuilder().setState(start.getState()).setNowMillis(456)
        .setCompletion(Completion.newBuilder().setOperationId(b.getOperationId())
                .setValue(LocalValue.newBuilder().setLongValue(20))).build());
```

Use the generated classes in `com.relang.proto.StepProtos` and `com.relang.proto.ResumableStateProtos.LocalValue`.
The [tests](src/test/java/com/relang/bytecode/StepProgramTest.java) show both reply orders.

| Input | New commands | Returned state |
|---|---|---|
| Start with a unique execution ID | A and B in source order | Waiting on A |
| B returns 20 | None | Waiting on A, with B saved |
| A returns 10 | None | Result 30 |

- The typed JVM API accepts `defer_start`. Framed hosts persist the start after a successful `validate_only` request. A blocked start retains its inputs. Keep replies queued while the host is blocked. A resume with an unresolved wait or host blocker leaves state unchanged. A cancellation commits a terminal position and requests cancellation of pending operations.
- Each step runs until an unresolved await or completion. Deliver a matching reply to wake the wait. Supply the host clock in milliseconds for `now()` and handle creation.
- A dispatch creates its command immediately. A step can return commands alongside a final result. Use a named action such as `dispatch("quote", 21)` and return its operation ID with the reply.
- Arguments, replies and terminal results use [LocalValue](src/main/proto/resumable_state.proto). Use products or records for structured data and the typed `failure` field for an action failure. These values must contain no awaitable references. The step compiler rejects a program whose result or action argument has an awaitable type. A final declaration such as `let h = dispatch("load", 1)` yields `unit` and retains the command. Ending with a separate read of `h` would expose the handle as the result and fail compilation.
- Persist the entire `StepState` and enqueue new commands in one transaction, for example with an outbox. Serialize updates per execution or retry a failed compare-and-set against the latest state. Run workers only after commit. The raw step API exposes operation IDs for dispatch retries. Hosts using the [logical protocol](#event-time-and-delivery-identities) retain the original command key for each send and correlate replies by operation ID.
- Retrying an identical request reproduces its commands. The ordered operation table keeps pending arguments, creation ordinals and timestamps. On resolution it replaces the argument with its digest and records the reply digest and resolution order. The host retains any unacknowledged command in its outbox. Command history counts toward the state size limit. An identical completion has no effect. Foreign IDs and conflicting replies are rejected. A late reply for pending work can update its evidence after closure without changing the terminal result.
- Inspect the response alternative before reading state. A resource or policy block retains the preceding position and event. A terminal panic carries a stable ID and source span. A host receiving `terminal_panic` must commit the accompanying settlements, fence the preceding image and cancel pending work. A runtime fault (`PROGRAM_FAILED`) requires quarantine.
- The default integer profile allows 1,048,576 magnitude bits per integer, 1,048,576 bytes per numeric input and 16 MiB per framed snapshot. The profile belongs to the execution. An explicit increase allows a blocked event to retry with its original emission time. See [resource accounting](../development/decisions/007-arbitrary-integer-snapshots.md).
- Suspended calls use the default `relang.MaxContinuationDepth`.
- Use trusted state and matching module bytes. The module ID is the SHA-256 digest of the compiled bytes. The module includes source text for diagnostic locations and loads without parsing. Retain the immutable bytes when deploying new versions.

For a failed dispatch, take the operation ID and name from the actual command.
Use the original observation time and preserve the encoded reply for retries.

```java
var failure = ReLangFailure.dispatch(start.getState().getExecutionId(),
        b.getOperationId(), 456, b.getAction(), "provider offline");
var reply = Completion.newBuilder().setOperationId(b.getOperationId())
        .setValue(StateValueCodec.toProto(failure)).build();
```

For a new action failure in a child, encode the new value returned by
`failure.withParent(parentId)` for dispatch, payment or HTTP failures. Other hosts set `meta.execution.parentExecutionId`.
Preserve the original metadata on forwarded failures.

Both helpers live in `com.relang.nodes`. A root failure closes as Failed.
Returning a list containing that failure closes as Completed. The host can
inspect failure metadata independently of the optional diagnostic report.

## Architecture

The [language entry point](src/main/java/com/relang/ReLang.java) sends the ANTLR
tree and checked types to the [Bytecode DSL compiler](#bytecode-dsl). All entry
points use this interpreter, including embedded programs produced by `relangc`.
There is no backend selector. Remove `-Dpolyglot.relang.Backend` and
`Context.Builder.option("relang.Backend", ...)` when starting new executions.

The JVM distribution includes the optimizing Truffle runtime. Use the matching
GraalVM to compile hot guest functions. Host bindings, checkpoint processing
and provider operations run outside those compiled functions. Native executables
use an ahead-of-time build of the interpreter without a runtime guest compiler.

### Durable execution

[Random draws](../relang-docs/topics/reference-random.md) use the execution ID
and next position. Preserve `StepState.random_counter` in compiled steps
and `SnapshotHeader.random_counter` in worker snapshots.

The [version 9 worker snapshot](../development/decisions/039-dispatch-limits.md) supports
JSON and [Protobuf](src/main/proto/resumable_state.proto). Both carry the same header,
continuation, typed values, operation history, signals and terminal result. Use the same
source, compiler build and host binding version across restarts. The worker's
`codeVersion` binds the generated runtime identity, the source digest and the
host's binding version. For a named entry the private recovery digest covers every imported file,
the public selector and the supplied arguments. The code version in `describe`
excludes arguments so it stays the same for different inputs. Change the binding version when
an action signature or its semantics change.

A build mismatch reports `[RL3006] IncompatibleCode` before invoking providers.
An unsupported snapshot format is a separate host error. Both leave the input
untouched. Restore the matching build and bindings to continue. Resuming a closed
execution returns its recorded outcome. The host can still deliver eligible
work after success. Failure and cancellation prevent further sends.

Use `DurableWorker.start(store, bundle, entry, argsJson)` to validate and persist
a named root before execution. Pass optional initial host blockers after the arguments.
On restart, use `DurableWorker.open(store, bundle)` with the same module closure.
For custom hosts, pass the binding version and clock after `argsJson` on start
(before any blockers) and after `bundle` on open. Keep the original argument text
for CLI recovery. A suspension blocks guest code. Committed external work stays
eligible and deadlines continue to run.
Call `describe(id)` for a redacted view, `resume(id)` to run a ready continuation,
or `cancel(id)` to close an active execution. The guest reads `self.id` (String),
`self.createdAt` (UTC Timestamp) and `self.parentId` (String?, absent for roots).

Keep the checkpoint, its sibling `.inbox` and its `.blobs` directory together. See [managed recovery](../relang-runner/README.md). Use a new local file for each execution. Resume with the same input and output path to
commit further progress. The CLI returns 75 when an awaited operation is pending.
Pass [one explicit envelope](../relang-docs/topics/reference-cli.md#managed-events)
per invocation. A saved execution requires `--event` even if a timer is
overdue or a signal is buffered. Use `--inspect-state` to read the committed
summary. Avoid copying an execution to several writable paths, since the
revision check applies to one file.

```sh
relang program.re --input start.json --state-format protobuf --state-out run.pb
relang program.re --event event.json --state-format protobuf --state-in run.pb --state-out run.pb
```

[DurableWorker](../relang-runner/src/main/java/com/relang/nodes/DurableWorker.java) owns the durable
protocol. A start or an event that wakes a wait runs to the next blocked await
or terminal result. One revision commits that outcome with
the event and the entire batch of new intents. Creating handles and reading status
stay inside the same transaction. This example delivers a controlled response.

```java
var source = Source.create("relang", "let h = request(\"quote\", 21, 1, 5s); await h;");
var store = new CheckpointStore(Path.of("quote.pb"), "protobuf");
var worker = new DurableWorker(store, source);
var waiting = worker.run(null);
var id = waiting.state().getAwaitedHandleId();
var done = worker.dispatch(id, request -> (long) request.argument() * 2);
System.out.println(done.state().terminalResult()); // 42
```

For external providers, pass an explicit binding version, clock and event hook to
the full constructor. Reopen with `worker.load()` after a crash. Check the operation
history before dispatch. If the reply was lost, `confirm` records a verified receipt.
Only `invalidate` with evidence of no previous effect and a provider fence against
delayed sends can permit another attempt. The worker preserves an already committed
race winner during reconciliation. If resumed guest code raises an error,
reload the checkpoint. The confirmed receipt or invalidation remains recorded
with the prior continuation, including expiry before a send. Acknowledge a
confirmed receipt without repeating its effect. Check `cancellationRequested()` on pending
siblings before scheduling external work. A late response can still be recorded.
After cancellation or panic, late evidence updates the original request
without deciding a pending race or join. A completed owner retains outstanding requests. Dispatching eligible work leaves
the recorded result intact. A failed or canceled owner prevents new sends.

Use `signal` with a stable delivery ID and a
record matching its `signal` declaration. Supply a `Double` for a `Float` field
and a `Long` for an `Int` field. The worker rejects the wrong numeric type before
queuing the signal. Queueing and matching are separate transactions. A receive
registers before it can consume a signal. An embedded JVM worker can
schedule these events itself. At a pending wait, `run(worker.load())`
matches one eligible signal or fires one due timer or request deadline.
Use `fireTimer(id)` for a specific firing or `fireTimers()` for the first due
operation in registration order. Even at equal clock readings, the first
committed firing determines a race. A single event that decides two branches
breaks their tie by source position.

[Recovery tests](../relang-runner/src/test/java/com/relang/nodes/DurableWorkerTest.java) show both
storage formats, failure propagation, signal deduplication and interrupted traversals.
Direct polyglot evaluation exposes caller-managed snapshots. Use the worker when
effects require atomic persistence.

## Grammar

The full grammar is in [ReLang.g4](src/main/antlr/com/relang/parser/ReLang.g4).

[Numeric casts](../relang-docs/topics/reference-casts.md)
convert the stored value. For example, `1e30 as Int` produces
`1000000000000000019884624838656`. For a fractional `Float`, `as Int`
panics and `as? Int` returns `none`. Both forms respect the integer
magnitude limit.

See the [current syntax reference](../relang-docs/topics/reference-language-syntax.md)
for examples checked against the interpreter.

## Dependencies

| Dependency | Purpose |
|------------|---------|
| GraalVM Truffle API | Language implementation framework |
| Truffle Runtime | JVM guest compilation |
| GraalVM Polyglot | Host integration |
| ANTLR 4 | Parser generator |
| Gson | JSON serialization |
| Protobuf | Binary serialization |
| JUnit 6 | Testing |

## Testing

```bash
# Run all tests
./gradlew :relang-core:test

# Run specific test class
./gradlew :relang-core:test --tests "com.relang.ReLangTest"

# Run specific test method
./gradlew :relang-core:test --tests "com.relang.ReLangTest.testArithmetic"
```

### Bytecode DSL

```java
try (var context = Context.newBuilder("relang").build()) {
    var result = context.eval("relang", """
            fn scale(x: Int, by: Int = 2): Int = x * by;
            scale(x: 20) + 2;
            """);
    System.out.println(result.asLong()); // 42
}
```

The interpreter supports both function forms, named and default arguments, lexical
scope, loops, lazy boolean operators, string interpolation, records, products, pattern
matching and builtins. An `await` can suspend inside nested calls.

The compiler infers [suspension and purity](../relang-docs/topics/reference-functions.md#which-calls-can-suspend)
through recursive calls, fallback expressions and omitted defaults.
An ordinary call keeps every active caller across a wait. A read of
recorded handle state can be pure for one snapshot even if a later
event changes the answer. See [function hover and hints](../relang-docs/topics/reference-editors.md#reading-function-effects).

Use [`FunctionEffects.analyze(checked)`](src/main/java/com/relang/parser/FunctionEffects.java)
to query a declaration or call. A call summary excludes evaluation of supplied
arguments. To check a whole expression, `requirePure` follows its arguments
and helpers and reports the call path for a forbidden or unproven effect.
Ordinary function calls require no purity annotation.

For [string interpolation](../relang-docs/topics/reference-strings.md#string-interpolation),
the checker resolves both `$name` and `${expression}` in the surrounding scope.
If an embedded call suspends, the saved state retains the prefix already computed.
The [recovery example](../conformance/durability/interpolation/program.re) increments
a counter in the first expression and resumes the second with the counter still at one.

For a pending wait, the [managed worker](#durable-execution) records the suspended
frames and awaited handle. On restart, use the same source, bindings and compiler
build. Deliver the matching timer, signal or provider event to resume the program.
The [execution tests](src/test/java/com/relang/bytecode/ExecutionSemanticsTest.java)
exercise saved operands across waits.

```bash
# JVM checkpoint and recovery tests
./gradlew :relang-core:test :relang-runner:test

# On demand, check native interpreter recovery and mixed JVM and native restarts
./gradlew :relang-native:nativeInterpreterTest :relang-runner:nativeBytecodeTest
```

For Native Image tests, use the [matching GraalVM JDK](../CONTRIBUTING.md#prerequisites).
The native runner is a separate test executable in `relang-runner/build/native/bytecodePoc/`.

The [lowering pass](src/main/java/com/relang/bytecode/BytecodeLowering.java) turns checked
expressions into typed operations in evaluation order. For each resumable call or `await`, the [compiler](src/main/java/com/relang/bytecode/BytecodeCompiler.java)
pairs a yield with a restore label using a module-wide site ID. A heap stack holds caller continuations. The
yield saves in-scope variables, earlier operands, arguments and loop counters. The matching
branch restores those slots and consumes the resume value as the result of the suspended
expression. A fresh process can enter that branch directly, even inside a loop or conditional.
The compiler emits structured Truffle loops. Normal iterations return directly
to the loop guard. A loop with suspension sites has a single entry in its
parent's dispatch tree. On restore, each enclosing loop routes the validated ID
to the next block until the matching site reloads its slots and clears the ID.
Calls run directly when the compiler proves the entire call chain is
synchronous within 32 levels. Recursive calls, waits and commit barriers keep
their resume points.

The driver allows 100,000 resumable callers per execution by default, including
callers restored from a checkpoint. Exceeding the limit raises a runtime diagnostic
at the call site. Set the limit on the polyglot context with
`Context.newBuilder("relang").option("relang.MaxContinuationDepth", "20000").build()`.
Choose a lower limit for large frames or many concurrent executions. The limit
counts callers and does not bound total heap usage.

[Expression folding](src/main/java/com/relang/bytecode/BytecodeExpressions.java)
keeps adjacent single-use temporaries on the operand stack. Named variables and
saved operands retain their logical slots. The debugger uses a separate mapping
to the compact Truffle locals. See the [benchmark guide](../benchmarks/README.md)
to measure warmed guest execution and file restoration.

The [test runner](../relang-runner/src/test/java/com/relang/bytecode/DurableContinuationTest.java) compares
live continuations with a new process for each resume. The native task tests both native-only
execution and alternating JVM and native processes sharing a Protobuf checkpoint.
The test-only function `effect(x)` logs and returns its input. Tests compare the append-only
log at every suspension and at completion. Try changing the source snippets in that test.

The [checkpoint adapter](src/main/java/com/relang/bytecode/BytecodeProgram.java) uses the
versioned Protobuf schema. Each frame stores a layout marker and a resume ID in its execution
path. The current layout (`[-2, site]`) stores named slots and rejects earlier experimental
snapshots (including `[-1, site]`) and AST paths before executing a restored frame.
The [crash harness](../relang-runner/src/test/java/com/relang/nodes/GoldenRecoveryTest.java) also
restarts the managed worker at each commit, dispatch and acknowledgement boundary.
A real provider must support reconciliation for uncertain external outcomes.

### Test Files

Sample programs are in `src/test/resources/samples/`:
- `factorial.re` - Recursive factorial
- `fibonacci.re` - Fibonacci sequence
- `checkpoint_loop.re` - One timer wait per iteration

## LSP Server

See [relang-lsp](../relang-lsp/README.md) for launch instructions and editor capabilities.

## Extending

### Adding a language operation

1. Check the grammar and type checker, including failure locations.
2. Define evaluation order and saved operands in `BytecodePlan` and `BytecodeLowering`.
3. Emit the operation in `BytecodeCompiler` and implement its semantics in `DurableRoot`.
4. Test uninterrupted execution, suspension inside the operands and recovery in another process.

### Adding a New Runtime Type

To add a new runtime type (e.g. `Regex`) that works with the LSP hover, debugger, and polyglot interop:

1. **Create the type class** implementing `TruffleObject` with `@ExportLibrary(InteropLibrary.class)`:
   ```java
   @ExportLibrary(InteropLibrary.class)
   public final class ReLangRegex implements TruffleObject {
       // ... fields and methods ...

       @ExportMessage boolean hasMetaObject() { return true; }
       @ExportMessage Object getMetaObject() { return ReLangMetaType.REGEX; }
       @ExportMessage Object toDisplayString(boolean allowSideEffects) { return toString(); }
   }
   ```

2. **Register the meta type** in `ReLangMetaType.java`:
   ```java
   public static final ReLangMetaType REGEX = new ReLangMetaType("Regex");
   ```
   Also add a case to `isMetaInstance()`.

3. **If the type maps to a Java primitive** (like `Long` → `Int`), add a case in `ReLang.getLanguageView()`:
   ```java
   if (value instanceof MyJavaPrimitive) return new ReLangLanguageView(value, ReLangMetaType.MY_TYPE);
   ```

4. **Update serialization** — make the type `Serializable` and add it to `StateValueCodec` and to `LocalValue` in `resumable_state.proto`. Otherwise a suspended `await` fails when a variable holds a value of this type. Cover it in `ReLangStateValueTest`.

Without steps 1-2, hovering over a value of the new type in VS Code / IntelliJ will show no type information.

### Debugger scopes

[BytecodeScopes](src/main/java/com/relang/bytecode/BytecodeScopes.java) exposes read-only lexical bindings
for an instrumented source location. The saved frame uses stable slot keys, independent
of these debugger indexes or the internal instruction sequence.

## Action admission

The [dispatch limit example](../relang-docs/examples/step/dispatch-limit.re)
creates three handles and admits two actions. Publish only admitted work.
A free slot can admit a queued action after restart or successful closure.
An uncertain attempt still owns its slot. See the [recovery contract](../development/decisions/039-dispatch-limits.md).
