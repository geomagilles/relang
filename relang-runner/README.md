# ReLang runner

Use this module to execute ReLang programs with managed storage, scheduling and external actions.
The [core](../relang-core/README.md#event-driven-execution) owns evaluation and can run without this module.
The JVM launcher, native interpreter and compiled standalone programs use the runner.
The [native library](../relang-native/README.md#managed-runner) exposes this module through
a separate managed API. The step entry points still use core directly.

```sh
./gradlew :relang-runner:installDist
bin=./relang-runner/build/install/relang-core/bin/relang-core
"$bin" examples/order.re --state-out run.pb --state-format protobuf --trace \
  --input '{"executionId":"order-1","eventId":"start","timestamp":1000,"type":"Start"}'
```

Exit 75 indicates suspension. The example registers a timer due at 2000 UTC
milliseconds. The caller supplies [one event](../relang-docs/topics/reference-cli.md#managed-events)
per invocation, as a file or inline JSON. To deliver the firing, use
`--event event.json --state-in run.pb --state-out run.pb --state-format protobuf`
with the same program. Use the original execution ID and the timer operation ID
from the trace. The [walkthrough](../relang-docs/topics/howto-suspend-resume.md)
shows how to construct the event. Without an event, `--state-in` is an error.
The launcher never selects a due timer, buffered signal or retained input
on its own.
See [embedding and provider examples](../relang-core/README.md#durable-execution).

For a primitive with a visible source, `wait task` selects the original
handle on success. Use `await task` to collect the reply. A stored
selection can survive another suspension, as in the
[two-reply example](../conformance/events/wait-await/worker.re).
The host delivers one reply per request even when the program uses
both prefixes. A successful absent reply still selects the handle.

For a list, `await [a, a, b]` collects three outcomes in input order.
Deliver each request once under its original operation ID. A failure
or cancellation stays at its position, including both positions if
`a` fails. An empty list returns immediately. The
[positional example](../conformance/events/positional-await/worker.re)
checks the same result with either reply arriving first.

## Database worker providers

For the [JVM database worker](../relang-worker/README.md#linked-actions),
implement `com.relang.nodes.ActionRunner.Provider` for payments or HTTP GET. Use the
stable command key for idempotency and track each attempt separately.
Use `send` for the authorized call and `reconcile` for a lookup only.
Return `Confirmed` with the original typed outcome and evidence, or
`Unknown` when you cannot determine what happened. Return
`Fenced` only with proof that no effect occurred and that even a delayed
sender can no longer apply the original attempt. See
[recovering an uncertain request](../relang-docs/topics/reference-worker.md#recovering-an-uncertain-request).

## Tracing a live worker

Add [`--trace`](../relang-docs/topics/reference-cli.md#tracing-a-saved-execution)
with `--state-out` to write JSON lines to standard error on the JVM launcher,
native interpreter or a managed standalone executable.
For an embedded JVM worker, use the worker returned by
`worker.withTrace(System.err::println)`. Attach a sink again after reopening.
The callback runs synchronously. Keep it short. A runtime exception from
the sink drops the observation without rolling back a commit.

Read the `phase` before counting commands. A `commit` reports the ordered
batch. An `idle` resume or a `duplicate` delivery adds no commands.
A `RegisterTimer` or managed `Dispatch` command includes its absolute
`deadline` in UTC milliseconds. A `dispatch` observation identifies an
attempt to send a request. Match its operation ID
to the original command, even when a retry changes the attempt ID. The
file launcher itself has no provider to send requests.

The trace omits guest values and hashes external event IDs. Use the
original command key for provider deduplication. A process can stop
between a durable write and its observation. Recover from the store
and provider evidence even if the corresponding trace line is missing.

## Recovery

Give each execution a fresh path on a local filesystem supporting file locks, atomic replacement and
directory sync. Keep the checkpoint, its sibling `.inbox`, the `.blobs` directory and the matching build together.
Keep the stable `.lock` file in place. Restrict access to the entire store. The journal includes input
values and command arguments. Its checksum detects corruption, not malicious tampering.
Use a single writable copy. Copying a checkpoint to a new path with the CLI preserves its journal
and command namespace but the locks on the two paths are independent.

For a [read-only summary](../relang-docs/topics/reference-cli.md#inspecting-a-checkpoint),
run `relang-core --inspect-state run.pb --state-format protobuf` from the JVM
distribution or use `relang` in place of `relang-core` with the native interpreter.
Omit the format for JSON. This requires a committed checkpoint,
its journal and the blob directory. A pending timer stays pending. Use
`operationId` to match outstanding work or history to a trace.

Use `worker.load()` to open the last committed checkpoint for recovery. Opening reconciles interrupted
writes without entering guest code. Call `worker.run(loaded)` to replay an admitted event before scheduling
more work. After interruption before the first checkpoint, repeat the original start with the same build.
A terminal panic permanently closes the execution. Inspect its ID, code and source span.
For `INVALID_RECORD_CAST`, `recordError` also reports the failing field path,
expected type and observed JSON kind. Reopening retains that diagnostic.
A resource suspension retains the input until an explicit profile change or cancellation.
A parked input requires explicit correction or cancellation. Verified provider evidence can still commit
while the input is parked, without advancing guest code. A changed build, binding or unrelated
checkpoint and journal pair fails before publishing commands.

For external events, call `deliver(sourceId, acceptedAt, envelope)` with a stable producer-scoped
delivery ID, receipt time and original event ID. The envelope timestamp is the first emission time in
UTC milliseconds. Delivering the same event again returns the committed state or reuses the pending input.
Conflicting reuse fails. Use `correctNext(eventId, replacement)` for a rejected local reply to the
same operation. The original delivery identity and times stay fixed. Convenience methods generate
internal event IDs and provide crash replay. Payload equality alone cannot identify external deliveries.

Pass `request.commandKey()` through to an idempotent provider. Keep its recorded outcome throughout
the redelivery window. A key combines the persistent namespace, unpadded base64url execution and event
IDs and decimal batch index, separated by dots. An attempt ID can change on retry. The command key stays
fixed. A key alone cannot authorize a resend. After an uncertain attempt,
confirm the result with the original receipt or require proof of no effect
and a fence against later sends. A verified result settles the operation.
Only a fenced invalidation can return it to dispatch under its saved
budget and deadline. Reject stale attempts and changed evidence. Repeat
an interrupted acknowledgment independently of the action.

Check [every unknown operation](../relang-docs/topics/reference-recovery.md#when-the-caller-can-continue)
before allowing the caller to continue. A timer winner or successful reply
can be recorded while the remaining operations keep guest code suspended.

## Managing children

Use [DurableWorker](../relang-docs/topics/reference-recovery.md#managing-a-child)
to drive each committed spawn. Call `findOrCreateChild` for admission
and `child` for lookup. Resume a deferred child explicitly. Apply a
pending cancellation to an existing child with `cancelChild` and deliver
the durable outcome with `reportChild`. Preserve the parent and each child's sibling checkpoint file
`.relang-child-UUID`, journal `.relang-child-UUID.inbox`, directory
`.relang-child-UUID.blobs/` and lock `.relang-child-UUID.lock` in one
backup. Restore them together. Losing both mirror and journal looks
like a child that never started and risks repeating its effects.

Configure [child deadlines](../relang-docs/topics/reference-recovery.md#scheduling-a-child-deadline)
with `SpawnSupport.withDeadlines`. Deliver a due firing with `fireTimer(id)`.
Recover the cancellation command even if the parent closed at timeout.

## Joining managed work

For `let group = a and b`, `wait group` selects the two original handles and
`await group` collects their values in source order. The first failure settles
the join with one `AndFailed` cause. While the workflow handles that failure,
the worker can still dispatch a pending sibling or match a shared receive.
Use `b.cancel()` to withdraw a private branch. Calling `group.cancel()` also
reaches pending leaves shared with other joins, even after the join failed.

For `a or b`, `wait` selects the original winning handle and `await`
collects its value. Work that loses a race remains eligible. The first
recorded success wins. If one input settles multiple branches together,
the first successful operand in source order wins that tie. A later
success cannot replace the decision. When every branch fails, `OrFailed`
keeps one cause per direct operand, including repeated handles.

For [approval.decide](../examples/signals/approval.relang), use a
[SignalAccepted event](../relang-docs/topics/reference-cli.md#managed-events)
to store the message and a separate SignalMatched event to deliver it.
Preserve the signal ID on retry. Use the receive operation ID for matching,
even when the program awaits a race. A plain Resume cannot deliver a signal.

Keep a reference to any receive you intend to withdraw. Call `cancel()`
when the race resumes the workflow to prevent another match. If the
workflow is waiting elsewhere, the receive can still consume a signal before
that call. If the race has woken the caller but reconciliation prevents it
from running, incoming signals stay buffered. Matching waits for the caller
to run or the owner to close.

## Cancellation and recovery

A workflow can call `task.cancel()` or `tasks.cancel()`. The worker withdraws
a local timer, receive or unsent request in that transaction. An effective
withdrawal yields `ActionCanceled`. If a send may already have reached its
provider, preserve its attempt ID and use `confirm` or `invalidate` to reconcile it.
A late success can still settle that operation.

After successful closure, keep delivering eligible external requests under
their recorded IDs. Failed, canceled and panicked owners prevent new sends.
A late receipt never restarts closed workflow code. Check
`handle.cancellationReason()` for the effective request reason. An empty string
means no request. The [version 9 snapshot](../development/decisions/039-dispatch-limits.md)
and journal retain the evidence together. Keep the two files paired with the same build.

The worker commits the next [random draw](../relang-docs/topics/reference-random.md)
position with the live values. Replaying a transition after a crash before
commit reuses its positions under the same execution ID.

## Failed actions

For a [linked payment](../relang-docs/topics/reference-operations.md#typed-payment-actions),
return a `payments.Receipt` or `payments.Declined` record as data.
Use `PaymentBinding.failure(executionId, request.operationId(), observedAt, request.name(), reason)`
for a provider failure. See [payment recovery](../relang-docs/topics/reference-recovery.md#recovering-a-payment)
for policy configuration, repair and retained replies.

For a [linked GET](../examples/bindings/fetch.relang), use
`HttpBinding.fixture(executionId, request.operationId(), observedAt, (String) request.argument())`
for [local replies](../relang-docs/topics/reference-runner.md#local-http-replies).
Preserve the operation ID, observation time, headers and body for replay.
A lost reply requires reconciliation even after the deadline.

For a definitive infrastructure failure in a generic request, return
`ReLangFailure.host(executionId, request.operationId(), observedAt, request.name(), reason)`
from a provider. Record `observedAt` in UTC milliseconds. A business refusal can
remain an ordinary successful value. A failure for another execution or request
is rejected before receipt admission. Preserve the original value on replay.

An outermost failure closes the execution as `Failed`. A returned list containing
the same failure closes as `Completed`. Use `worker.describe(executionId)` for a
redacted view. Its `failureReport(failure)` links attempt summaries by failure ID.
The report is optional. Obtain `sourceOperation(failure.sourceId())` to distinguish a
pending action from one with no local history. Recovery reads the checkpoint and
journal independently of these projections.

## Managed journal format

[Managed inbox version 2](src/main/proto/managed_inbox.proto) implements the
[063 amendment](../development/decisions/008-unified-execution.md#managed-journal-amendment-for-063).
The JSON or protobuf checkpoint carries the guest state. The journal points to an immutable
manifest by size and SHA-256. It also protects host evidence, pending events, the integer
profile and the terminal outcome. Store the original emission time separately from receipt time.
See [panic and recovery](../development/decisions/010-panic-record.md).
The sibling file is always a binary protobuf.

| Record | Contents |
| --- | --- |
| Inbox | `ReLang-managed-inbox/2`, namespace UUID, permanent execution claim, build, previous ledger, optional preparation and SHA-256 checksum computed with that field cleared |
| Ledger | Revision and checkpoint checksum (absent before the first checkpoint), at most one pending input, consumed and superseded entries |
| Input | Source identity, receipt time, encoded envelope and parked flag |
| Entry | Original input, supersession flag and ordered publications with encoded command and acknowledgment |
| Preparation | Target revision and checksum, consume, rebind, supersede, retain or copy action, optional entry and imported ledger for a copy |

[JournalCodec](src/main/java/com/relang/nodes/JournalCodec.java) encodes envelopes with `RLE1`
and issued commands with `RLC1`. Both carry execution and event IDs. Envelopes add the emission
time and tagged event. Commands add the zero-based batch index, operation ID and tagged command.
Tags and flags use one byte. Integers use big-endian order with 64-bit times and 32-bit lengths,
counts and indices. Strings use UTF-8. Language values use LocalValue protobuf bytes.

Under the checkpoint lock the runner records admission before guest execution, then prepares the target
before every checkpoint replacement. A matching predecessor discards the preparation. A matching target
finalizes the ledger. Any other pair fails closed. Journal-only changes such as an acknowledgment use one
atomic replacement. History is retained for the lifetime of the execution. Storage and rewrite cost grow
with the history. No legacy upgrade or distributed writer lease is provided.

## Storage limits

Runner replies have a budget of 96 nested protobuf messages. Each list
or product pair around a scalar uses two levels. While a positional
`await` is active, the runner reserves two levels for the collected list
and two more for each enclosing join pair. A direct reply can therefore
contain up to 47 nested lists around a scalar, or 46 under one pair.
The runner rejects deeper replies before recording the receipt.

The local store retains old manifests and immutable blobs. Each manifest includes
the ledger history. Disk use can grow quadratically with the number of commits.
Monitor free space and preserve the complete store while readers or copies may
still reference earlier revisions. [060](../development/versions/060-v01-readiness/plan.md)
owns storage qualification and safe reclamation across readers, interrupted copies and restarts.

## Action admission

The [dispatch limit example](../relang-docs/examples/step/dispatch-limit.re)
creates three handles and admits two actions. Publish only admitted work.
A free slot can admit a queued action after restart or successful closure.
An uncertain attempt still owns its slot. See the [recovery contract](../development/decisions/039-dispatch-limits.md).
