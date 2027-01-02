# State formats

The same program can use different persistence protocols depending on its host.

## Worker snapshot version 9

The file launcher, compiled executable and `DurableWorker` use a worker snapshot.
JSON and Protobuf encode the same logical state. The file extension has no effect on the
chosen encoding. See the [launcher options](reference-cli.md).

| Data | Purpose |
| --- | --- |
| Format version, source digest, code version and backend | Reject incompatible execution before entering the program |
| Execution ID, UTC creation time and optional parent ID | Keep the same identity after restart |
| Named start record and host blockers | Retain checked arguments when the first transition cannot run |
| Continuation frames, site IDs and typed live slots | Resume suspended calls with their earlier operands |
| Awaitable table, operation history and signals | Preserve outcomes, pending work and delivery information |
| Closed state and terminal result | Preserve the final outcome across restarts |

The required `dispatchLimits` array stores [action limits](reference-operations.md#limiting-a-batch-of-actions),
member IDs and reserved IDs in creation order. Protobuf uses field 9,
`dispatch_limits`. A missing field is invalid, even with no limited actions.
A nonpositive limit records `INVALID_CONCURRENCY`. An unsupported overlap
records `OVERLAPPING_LIMITS`. Both identify the method name.

The worker saves the next [random draw](reference-random.md) position
in `SnapshotHeader.random_counter` (22). JSON stores `header.randomCounter`
as a decimal string. The field is required even at zero. A deferred start
must have position zero. A negative position is invalid. The runtime
refuses another draw when the counter reaches the signed 64-bit maximum.

The pinned integer profile limits numeric input bytes, magnitude bits and snapshot bytes.
A resource suspension retains the input. A terminal panic retains its ID, code and source span.
For a strict record cast, `INVALID_RECORD_CAST` carries a bounded
`recordError` string such as `$.items[0].id expected Int observed string`.
The protobuf field is `record_error` (6). Other panics omit it.
A managed store can retain a blocked start before it has a checkpoint.
A typed optional unwrap on absence records `ABSENT_OPTIONAL` at the bang.
A failed operation retains its failure ID, operation ID, timestamp and execution.
A failed join retains the decisive cause. A failed race retains all causes in
operand order. Recovery rejects a failure missing its operation ID.

A [product](reference-products.md) stores exactly two
ordered components. Both encodings preserve each nested pair. If execution
pauses while computing the last component, the worker retains the earlier
operands and their grouping.

<code-block lang="text" src="../examples/state-format/saved-pair.re"/>

This example uses a worker with an `echo` provider that returns its argument.

## Failure identity and causes

A [failure](reference-failures.md#failure-variants) has a nonempty ID and
source operation ID. The worker preserves both when forwarding a failure.
Keep the original execution reference and timestamp. A generic host request
uses `HostError` and a generic step dispatch uses `DispatchError`. The
[payments family](reference-operations.md#deadlines-and-outcomes)
admits only `ProviderUnavailable` and `InvalidRequest`. These errors each
contain one string field, `reason`. The [HTTP family](reference-failures.md#failure-variants)
admits `InvalidRequest`, `HttpStatus` and `InvalidResponse`. Keep the original
headers and bytes when recording a status error.
A missing source, wrong family, malformed field
or a conflicting definition of an existing failure ID invalidates the input.

A failed join retains the decisive direct child and its resolution order.
If two operands of a race refer to one operation, both positions remain
in `causes`. JSON and Protobuf store shared composite causes by ID with
a private `$nodes` table. References must resolve to earlier nodes.
Cycles, duplicate definitions and unreachable entries are rejected.
In a `FunctionFailed` value, `childExecutionId` identifies the reporting
child. A forwarded cause keeps its original execution metadata.
A compensation record can name the same forward operation more than once,
but each failed correction needs its own failure ID.

Use the JVM worker's `describe` result to look up `sourceOperation(sourceId)`
across pending and past work. For a known failed request in this execution,
`failureReport(failure)` returns a redacted ID and attempt history. It can
be empty for an unrelated failure. This optional report is diagnostic only.
Recovery uses the saved failure and operation state.

## Managed worker journal

The `relang-runner` module stores a binary Protobuf journal beside each checkpoint.
For example, `--input start.json --state-out run.json` creates `run.json`, `run.json.inbox` and the directory `run.json.blobs`.
Leave the sibling `run.json.lock` in place. The worker uses it to serialize store updates.
The journal format is `ReLang-managed-inbox/2`. It keeps the original event and
its emission time, committed command identities and delivery acknowledgments.
A restart can then use the original event time even when the host clock has advanced.

To [read the committed summary](reference-cli.md#inspecting-a-checkpoint)
without changing the store, pass the checkpoint path to `--inspect-state`.
After an interruption the journal may still describe a prepared update.
If the manifest points to the previous revision, inspection reports
that revision. If it already points to the committed target, inspection
can report the new revision even when the checkpoint file still holds
the previous one. Inspection leaves both files untouched.

For recovery, supply [one event](reference-cli.md#managed-events) with `--event`
and pass the checkpoint path to `--state-in` and `--state-out`. The worker checks the journal against
the checkpoint revision and checksum. Keep the entire store together with the matching
source, runtime build and host bindings. Back up all three paths while the worker is stopped.
Protect all three paths as application data because they can contain provider inputs
and outcomes. Use the store API for updates. See [reopening a JVM worker](reference-recovery.md#reopening-a-jvm-worker) for admitted and parked events.

### Child records

The managed journal stores an ordinary `Spawn` as command 6 in RLC1
and a timed spawn as command 7. It records
`ChildReported` and cancellation by the parent as events 12 and 13
in RLE1. The manifest identifies child results as `ReLang-child-result/1`.
Keep the command's argument list, ordinal and integer profile with the
[original parent and child stores](reference-recovery.md#managing-a-child).
Preserve the parent and each child's sibling checkpoint file
`.relang-child-UUID`, journal `.relang-child-UUID.inbox`, directory
`.relang-child-UUID.blobs/` and lock `.relang-child-UUID.lock` in one
backup. Restore them together. Losing both mirror and journal looks
like a child that never started and risks repeating its effects.

## Execution identity

A root can read its identifier as `self.id`, its creation time as `self.createdAt`
and its absent parent as `self.parentId`. The time is a UTC timestamp. It stays
fixed when the host supplies a new clock on resume.

This single-file step module receives the integer 7. The first resume leaves
the wait pending. The reply to command 0 lets the function return its owner's ID.

<code-block lang="text" src="../examples/state-format/lifecycle/orders.relang"/>

Use the host's `describe` operation to inspect the code version, suspension
reasons, wait IDs, committed decisions and outstanding work. A host blocker
can suspend a start with no wait ID. A pending wait can coexist with a blocker.
Canceling the owner fixes its outcome and prevents further sends. A late reply
can still update the operation history.

## Cancellation history

The worker stores the effective request reason in `AwaitableHandleProto`
field 11, `cancellation_reason` (`cancellationReason` in JSON).
The step protocol uses `StepOperation` field 9. The string is empty
when the request flag is clear. A program request records `requested`
and owner closure records `owner`. A group decision leaves other
operations eligible. A later success can coexist with a request.
Use the operation result to determine whether cancellation took effect.

The step host supplies [withdrawal evidence](reference-step.md#withdrawing-a-command)
anew for each transition. Never reuse that evidence from a previous
revision after reopening a store.

## List collection

During [list collection](reference-list-await.md#resuming-a-partial-list),
the suspended frame stores the input handles under `$positions` and
the current zero-based index under `$position`. Keep repeated
references in the list. Earlier positions have settled in the operation
table. Later positions may already have replies too.

On recovery the runtime checks list membership, the index, the settled
prefix and the awaited operation ID. The worker and step host resume
that wait without evaluating the list expression again. Keep the
original build with the checkpoint.

## Local references and external values

A checkpoint keeps references to the local operation table. If both parts
of a pair refer to one timer, resolving it through either reference updates
what the other observes after restart.

Only data can cross a host boundary. An entry with a parameter of type
`[*Int]` is invalid even if the caller sends an empty list. A union
with a handle in one alternative is also invalid as a payload, whichever
alternative the caller selects. For a field of type `[Float]`, send
`[42.0]`. The integer tag in `[42]` fails validation. Keep handles inside
the execution and send the data obtained after waiting.

## Step protocol

`StepState.dispatch_limits` (21) stores the exact positive limit and
member ordinals. `StepOperation.queued` (11) distinguishes actions waiting
for admission from active ones. Replay the [command batch](reference-step.md#dispatch-admission)
atomically with its state. A pending admitted action keeps its slot
across retries. A failed owner can also retain suppressed queued work.

A suspended branch may require a more specific value than a local declaration.
For example, after `if n != none`, the present branch requires an integer for
`n: Int?`. Replacing the saved integer with `none` makes that continuation
invalid. The program checks this before resuming the branch.

After a successful `catch` with an infallible fallback, a saved opaque
reply can contain nested failures, but a top-level failure is invalid.
The compiled slot descriptor `SuccessfulUnknown` preserves this check.

A [child start](reference-step.md#starting-a-child) supplies `ChildOrigin`
in `StepRequest.child` (20). The child retains its parent ID, ordinal and
function in `StepState.child` (19). The reporting event uses
`StepRequest.child_reported` (21). New child policies arrive in
`StepRequest.child_timeouts` (23). The compiled module records whether
each target is eligible. Keep both deadline fields on a timed dispatch.
A winning tick records the observed firing time in the optional
`StepOperation.child_timeout_at` (10). Preserve `cancellation_requested`
after the parent handle resolves.

The compiled step state keeps the next draw position in the required
`StepState.random_counter` (20). It advances independently of operation
IDs. Save it with the continuation, including live operands.

The compiled module tag is `ReLang-step/20`. The compiled module carries
the result type and linked declarations for checking data after restart.
The reference runner uses
`ReLang-runner/7` and `snapshotFormat` 7. Each product in a step value
also has two components. Use ABI 3 and RLS3 framing for map-capable clients.
A map stores its key type and ordered entries, including explicit absence.
An empty map keeps its key type. The reader rejects duplicate keys or a key
of the wrong type before dispatch. See the [map decision](https://github.com/geomagilles/relang/blob/specs/development/decisions/011-immutable-map-snapshots.md).
See the [ordered products decision](https://github.com/geomagilles/relang/blob/specs/development/decisions/012-ordered-products.md).

A runner using `StepProgram` or the native step library persists a Protobuf `StepState`
and the immutable `.rbc` module. A checkpoint in this state identifies the module by
its digest. A step can also return commands, even when it reaches a final result.
Commit the consumed event, returned state and full command batch together
before dispatch. The operation table retains creation order and pending
arguments. After resolution it stores digests of the argument and reply.
The outbox keeps the original command until acknowledgement. Even compact
history grows with each operation and can exhaust the snapshot budget, which defaults to 16 MiB. A late reply can settle a pending operation after the
owner finishes. The terminal result remains fixed.

For [signal delivery](reference-step.md#delivering-a-signal), keep
`StepState.signals` (field 17) in acceptance order. Each record includes
the signal ID, channel type, value and `consumed_by`. An empty
`consumed_by` marks a buffered message. After delivery it holds the
receiving operation ID. Keep the record for duplicate acknowledgements.
`StepState.receives` (field 18) preserves registrations in creation
order. Skip withdrawn and resolved waits when matching. A withdrawn
wait can have a zero resolution order when its owner has closed.

If delivery causes a terminal panic without a replacement state,
save `StepResponse.settled_signal` with the panic. Use both IDs and
the original `matched_at` time for recovery. A new match request
omits this time and supplies the event clock in `now_millis`.

`StepState.timers` (field 15) records each timer's operation ID, creation
order, creation time and absolute deadline. Relative timers also retain
their duration. Keep the resolution order, firing or cancellation time
and withdrawal flag. Rebuild the schedule from pending registrations
after a restart. Avoid scheduling a second firing for a queued event.

If a firing leads to a terminal panic without a replacement state,
retain `StepResponse.settled_timer` alongside the panic. The host can
apply the observed firing to the previous timer history without
repeating guest execution.

`StepState.joins` (field 14) records [joins](reference-step.md#joining-commands)
and [races](reference-step.md#racing-commands) in creation order.
Keep each group's ID, ordinal, creation time and direct child IDs,
including repetitions. A zero resolution order means the group is
pending. Once the owner closes, the step host freezes pending groups.
Later replies still settle individual commands. A managed worker may
also settle a discarded group after normal completion. After cancellation
or panic, late evidence updates the original request and leaves pending
groups undecided. Neither host restarts the closed program.

`StepState.resolution_count` (field 7) counts distinct resolution orders.
A successful command and the groups it resolves successfully in the
same transition share one order. A group created later from settled
children gets a fresh order. For [a tie](reference-coordination.md#identifying-the-winner-after-restart),
the first successful operand in source order wins.

In `StepJoin`, field 8 (`race`) distinguishes the two operators.
A failed join records the decisive child ID and failure digest.
A successful race stores the winning direct child ID in field 6.
A failed race has no winner and retains its failure digest in field 7.
Keep these records even when the program no longer holds a separate name
for each child. A terminal panic can exceed the snapshot budget.
When replaying settlements against a prior operation graph, preserve
`StepResponse.join_resolution_time` (field 10) with the panic.
The host can then recover the decisions without running guest code.

### Reconciliation state

A raw step host reads its attempt journal under the store lock. Supply
the pending operation IDs with unknown outcomes in
`Control.uncertain_operation_ids` (field 8) at the current generation
and revision. Sort them in UTF-16 order, remove duplicates and exclude
them from `withdrawable_operation_ids`. An operation with unknown delivery
cannot be treated as unsent.

Use the set from **before** the event, even when confirming one of those
operations. For two [lost replies](reference-step.md#reconciling-lost-replies),
the first confirmation includes both IDs. After committing that step,
the second confirmation includes only the remaining ID.

`StepState.reconciliation_ready` (field 16) records that the saved wait
has resolved while guest code is blocked. Preserve the checkpoint,
decisions and attempt journal together. The flag clears on guest entry
or closure. A `Tick` skips uncertain operations. A terminal
`NoEffect` verdict uses `reserved_before_closure` only when the journal
proves the verdict was reserved before owner cancellation.

The reference runner persists inputs in arrival order. While the owner
is live it processes the oldest uncommitted reply first. At closure it
records all verified reservations, even behind an earlier queued clock
event. It preserves the input ordinals and archives any resource-limit
diagnostics. The closed owner never runs again.

A worker snapshot cannot be passed to the step API. Retain the original execution host
when recovering work. See [runtime versioning](explanation-runtime-versioning.md).
