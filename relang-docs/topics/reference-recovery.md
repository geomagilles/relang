# Recovering an execution

Start with the last committed state and the oldest unprocessed input.
The same input can wake guest code, record a provider reply and produce a
batch of commands. Persist the transition before publishing any new work.

For example, the worker below asks an echo provider for a quantity and then
sends the computed total. The second request depends on the first reply.

<code-block lang="text" src="../examples/recovery/receipt.re"/>

With the example provider, the first reply is 7 and the second is 21.
Suppose the worker stops after recording the first incoming event but before
committing the total request. On restart, process that event at its original
time. If the total request was already committed, recover its delivery record.
Starting the script again could send the same total twice.

## Choosing what to commit

The execution protocol distinguishes four outcomes for **one input**. They
describe what the host may persist, independently of whether the program
has finished.

| Outcome | What the host does |
| --- | --- |
| `Applied` | Commit the consumed input, state and entire ordered command batch together. Check each command's eligibility before sending. |
| `Rejected` | Keep the prior execution state. Publish nothing. Retain a rejected queued reply for correction. |
| `Blocked` | Save the blocker and diagnostic. A blocked start can be consumed into a checked start record. A retained input stays queued. Issue no new commands. |
| `EvidenceCommitted` | Save the verified change and any required cleanup even though guest evaluation failed. Report the diagnostic. Do not publish speculative work. |

Consider a provider that confirms a charge. If the code awakened by that
confirmation fails, the managed worker can keep the receipt and the earlier
continuation. A [winning race](reference-coordination.md#identifying-the-winner-after-restart)
or a [failed join](reference-coordination.md#inspecting-a-failed-group)
leaves its other operands eligible. Withdrawing an unsent attempt records its removal and
creates no provider verdict.

When the program [requests cancellation](reference-cancellation.md),
retain any uncertain attempt under its original operation ID. A deadline
alone cannot establish that the provider never acted. After restart,
deliver a queued outcome once. If the owner has closed, update operation
history without running the program again.

The [raw step interface](reference-cli.md#one-event-per-process) has no managed
provider ledger. On `PROGRAM_FAILED` the host keeps the prior state and the
reply itself. The four outcomes above are logical protocol outcomes, not
four process exit codes.

## Retrying a CLI event

Keep the original [JSON envelope](reference-cli.md#managed-events). If
the launcher stops while committing a firing, retry with the same build,
source, checkpoint and event. For example, repeat the last delivery in
the [timer walkthrough](howto-suspend-resume.md#continue-in-another-process).

```bash
relang-core order.re --state-in run.json --event event.json --state-out run.json --trace
```

Keep the IDs, timestamp and payload unchanged. If the Start response was
lost, repeat the same `--input` with the original output path. A committed
Start returns the current state without executing again. Recover outstanding
timer deadlines with `relang --inspect-state run.json`. If the firing already
committed, a duplicate cannot run the addition twice or register more work.
If the input is still awaiting commit, supply it again before attempting
another transition. Loading a checkpoint alone never processes a retained
input. Use `--inspect-state` to see the last committed revision.

## Reopening a JVM worker

1. Reopen the [whole checkpoint store](reference-state-format.md#managed-worker-journal)
   with the same source, bindings and build. Use `worker.load()` to inspect the
   committed state. Opening can finish interrupted storage writes without
   entering guest code.
2. Call `worker.run(loaded)` to replay an admitted input before scheduling
   more work. If the process stopped before the first checkpoint, repeat the
   original start with its original configuration.
3. If a rejected local reply is parked, inspect the diagnostic. Use
   `correctNext(eventId, replacement)` on the JVM worker for the same operation.
   The worker checks that the original input still fails before accepting a
   different reply. Its delivery identity and timestamps stay fixed. A later
   reply cannot jump the queue.

For external events, `deliver(sourceId, acceptedAt, envelope)` takes a stable
producer delivery ID, the receipt time and an envelope with the original event
ID and emission time. Reuse those identities on redelivery. Two independent
deliveries can have identical payloads. Conflicting reuse of an identity fails.

## Managing a child

A [spawn](reference-spawn.md) commits a command in the parent. Use its
operation ID as the child ID throughout recovery. Stop writers and back up the parent and all descendants together.
For each child preserve these siblings of the parent checkpoint, replacing
UUID with the child ID.

- `.relang-child-UUID` holds the checkpoint mirror.
- `.relang-child-UUID.inbox` holds the journal.
- `.relang-child-UUID.blobs/` contains the referenced data.
- `.relang-child-UUID.lock` coordinates writers.

Restore the whole family from one consistent backup before restarting.
Without both the journal and the checkpoint, a previously admitted child
looks like one that never started. Creating it again can repeat effects.
If the backup is incomplete, stop and reconcile before creating a child
or reporting cancellation.

1. Call `parent.findOrCreateChild(id)` on the JVM worker. It saves a
   deferred start or opens the existing child, even if a successful
   parent finished before the first admission. Use `parent.child(id)`
   for lookup alone.
2. For a deferred start call `child.resume(id)`. Supply subsequent
   events explicitly against the child's checkpoint.
3. After the child closes, call `parent.reportChild(id)`. Retrying a
   settled report leaves the parent unchanged.

For a pending cancellation, use `parent.cancelChild(id)` on an existing
child before reporting its outcome. Pending actions in the canceled
child carry reason code `"parent"`. If creation never happened,
`reportChild` can confirm absence and prevent later creation. Missing
or corrupt evidence of an admitted child requires reconciliation.
Never start a replacement.

The parent records the child's integer profile at the call site.
Use `findOrCreateChild(id, capacity)` to check placement. A 128-bit
intent still needs 128-bit capacity after a parent migration or a
change to a 64-bit default. If a migrated child returns a value too
large for an open parent, the worker blocks the parent and retains
the report. Increase the parent's profile and retry the pending
report. A late outcome cannot reopen a closed parent.

### Scheduling a child deadline

Wrap each JVM transition that can create a timed child in
`SpawnSupport.withDeadlines(Map.of("double", 10L), work)`. The setting
applies while `work` runs. The committed `Spawn` keeps the duration and
absolute deadline even if later settings change. Back up the deployment
settings with the store.

Use positive milliseconds. The creation time plus the duration must
fit in a signed 64-bit timestamp. At `Long.MAX_VALUE - 10`, a duration
of 10 succeeds and 11 overflows. The compiler must also prove the
[child path is eligible](reference-spawn.md#when-a-child-has-a-deadline).

If the worker raises `PaymentBinding.InvalidPolicy`, keep the journal.
Inspection identifies the `spawn` family and target in `policyError`.
No handle or command for the rejected call has committed. Repair or
remove the setting and call `parent.resume(parentId)` under the updated
policy. The worker rechecks the pending event with its original time.
For a manually installed policy blocker, call `revalidatePolicy(parentId)`
before the separate resume.

Schedule the firing from `Spawn.deadlineMillis()`. Keep tracking timed
spawns after a successful parent closes. A later timeout can resolve
a pending handle without changing that parent's final value. Deliver a
`TimerFired` for the spawn operation with `parent.fireTimer(id)`.
If the deadline wins, the worker commits the timeout and
`RequestCancellation(id)` together. After a crash, recover this
command even when the parent has finished. Prevent stale creation.
For an admitted child, call `parent.cancelChild(id)`. Inspect
`parent.child(id).describe(id)` for a late success or panic.
Neither a duplicate firing nor a late report replaces the timeout.

## Recovering a payment

A JVM worker can set the policy for a [typed payment action](reference-operations.md#typed-payment-actions)
with `PaymentBinding.withPolicies`. Pass a map of names to
`PaymentBinding.Policy(maxAttempts, timeoutMillis)` and the operation
to run on the current thread. An entry for `payments.charge` or
`payments.transfer` takes precedence over `payments`. For
[HTTP GET](reference-operations.md#http-get), use the same API with
`http.get` taking precedence over `http`. The default allows
one attempt with a 60-second timeout. A larger budget still requires
[proof before another send](reference-recovery.md#retrying-a-command-safely).

If the worker raises `PaymentBinding.InvalidPolicy`, keep the journal.
The invalid deployment settings prevented a commit. Even if the first
start failed before the checkpoint existed, the worker retained the
input and its timestamp. Reopen with the same code and bindings, correct
the settings and call `worker.resume(executionId)` under the repaired
policy. The new policy applies only to newly created actions.

If an admitted receipt exceeds the snapshot budget, the worker keeps
the input under `ResourceLimit` and withholds acknowledgement. Increase
the profile with `CheckpointStore.migrateProfile`, reopen and process
the retained reply. Do not send the payment again. Keep the original
operation ID, attempt ID, value and receipt for duplicate delivery.
A verified late result can update the evidence after closure without
restarting the owner.

## Recovering a limited batch

For a [limited batch](reference-operations.md#limiting-a-batch-of-actions),
the managed journal registers every request at the original commit.
An entry gives the operation a stable key. Only an admitted request can
start an attempt. Poll the runner for eligible work after every transition,
including late replies to a successfully closed owner. A retry uses the
same slot and key. A withdrawn queued request never used a slot.

## Tracing provider attempts

Use the JVM worker returned by `worker.withTrace(System.err::println)`
to follow a request across retries. The callback receives one
[JSON record](reference-cli.md#tracing-a-saved-execution) at a time.
Attach it again when you reopen the worker. Keep the callback brief
because it runs on the worker thread.

In the echo example, find the first request in the `commit` record.
Match its `operationId` to the `dispatch` record. Each echo request allows
one attempt. The reply that resumes the calculation creates a new request
with a different operation ID. A `duplicate` delivery adds no commands and
omits the timestamp. This includes redelivery of an input still held
by a resource limit. Check `blockers` before assuming it was consumed. The worker hashes external event IDs with SHA-256.
It also hashes execution IDs unless they use the worker’s lowercase
UUID format. Retain the
originals for redelivery. Use opaque IDs because hashes can still
identify predictable values.

With a [policy that allows retries](reference-operations.md#setting-a-request-policy),
a new attempt changes the `attemptId` while keeping the same operation ID.
The worker timestamps the attempt before sending and reports it when the
provider call returns or throws. A dispatch record alone cannot prove
delivery. Even a committed transition can be absent from the trace if
the process stops or the callback throws a runtime exception.

## Retrying a command safely

An operation ID identifies the work. An attempt ID identifies one try.
The managed worker's `request.commandKey()` identifies the committed command
across retries. Before sending, record the attempt under the current
store revision. After a crash, check the attempt journal before
authorizing a send. A worker that lost ownership must stop sending.

The trusted adapter checks the provider evidence against the saved
binding, execution, operation, attempt, key, payload and scope. The
runtime checks correlation and the typed result. An unavailable adapter,
failed conversion or negative lookup leaves delivery uncertain.
A key alone cannot prevent a delayed request from taking effect.
A provider cannot report a runtime `ActionTimedOut` as a reply.
An expired deadline can settle an uncertain send only after proof
that the attempt had no effect and cannot take effect later.

| Evidence after interruption | Next step |
| --- | --- |
| The provider recorded success or definitive failure | Confirm that outcome with the original receipt. |
| The provider proves there was no effect and delayed sends have been fenced off | Invalidate the uncertain attempt. Let policy decide whether another attempt is eligible. |
| The connection broke and the provider outcome is unknown | Keep the attempt outstanding. Obtain evidence before attempting another send. |

An attempt can return to dispatch only after the provider has ruled
out both a past effect and a future effect from delayed sends. Each
earlier attempt must already have been invalidated. Check the saved
policy in this order.

1. An effective cancellation settles the operation with `ActionCanceled`.
2. Otherwise an expired deadline settles it with `ActionTimedOut`.
3. If attempts remain, the host may send under a new attempt ID.
   Preserve the original operation and command key.
4. An exhausted generic worker request yields `ActionFailed` with
   `HostError`.

For a payment or HTTP GET with no attempts left, a fence alone cannot explain the
failure. If cancellation and deadline enforcement do not apply, the worker
rejects an invalidation and keeps the attempt outstanding. Confirm the
verified family error with its receipt. A [step host](reference-step.md#payment-commands)
includes the typed error in its fenced verdict.

An identical confirmation of the same attempt, receipt and value leaves the
checkpoint unchanged even after restart. A conflicting confirmation cannot
replace the earlier evidence. A newly signed receipt counts as different
evidence even if the value agrees. Neither a late success nor a late
failure from a fenced attempt can settle a newer attempt. If only the
acknowledgment was lost, repeat the acknowledgment without sending again.

### When the caller can continue

During [reconciliation](reference-step.md#reconciling-lost-replies),
every uncertain operation blocks guest code, including operations whose
handles the program discarded. Independent resolutions can still commit.
A deadline cannot settle the uncertain send. A separate timer can win
a race and keep that decision through a restart.

Reconcile each attempt individually. Once the final uncertainty clears,
a ready caller can continue with the recorded winner if other blockers
also permit it. For a live owner, resolve any
[resource limit](reference-recovery.md#resource-limits-and-panic) before
processing a retained result.

A closed owner cannot run again. At closure the reference runner
[commits verified reservations](reference-state-format.md#reconciliation-state)
and archives resource diagnostics. A verified late receipt still updates
delivery history without changing the owner outcome.

## Signals during reconciliation

Signal acceptance and matching are separate events. If a continuation is ready
but an uncertain attempt prevents it from running, the JVM worker and the
[step host](reference-step.md#delivering-a-signal) can still accept messages.
They defer matching on every channel, even after restart. For example,
suppose a 24-hour timer wins while a payment attempt remains uncertain.
The host can acknowledge a new approval after storing it. When the last
uncertainty clears, run the ready caller first. It can withdraw the
receive before the host considers the approval. Closing the execution
ends delivery. Keep the receipt so a retry can recover the acknowledgement.

## Resource limits and panic

An integer input, intermediate magnitude or saved state can exceed the
configured budget. `ResourceLimit` suspends execution. Reopening with unchanged
limits does not clear it. Preserve the blocked start or retained input. A
[reference runner](reference-runner.md#blockers-and-cancellation) operator
can use the Java `migrate` operation with an increased integer profile to
revalidate the limits, or cancel the execution. Keep the original event time.

A terminal panic closes the execution. Inspect its saved ID, code and source
span. Increasing a budget cannot reopen it. The host stops new sends, including
previously queued work that never went out. Preserve receipts and reconcile
attempts that might already have reached a provider.

For host-specific calls, see [C recovery](reference-native-builds.md#recovering-a-managed-call)
and [Python recovery](reference-python.md#recovering-an-interrupted-action).
