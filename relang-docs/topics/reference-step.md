# Step commands and execution identity

A step host runs a compiled program one event at a time. Use
`dispatch(action, argument)` to produce a command and a handle.
The host supplies the reply using the command's operation ID.
`bodySize(body)` returns the number of bytes in a `Bytes` value as an
`Int`. Both built-ins belong to the step compiler.

<code-block lang="text" src="../examples/step/byte-count.re"/>

The start event emits command 0 and saves a wait. The next event
returns 3 for that command, so the program finishes with 6. A transition
can emit several commands. Commit the state and the entire batch before
running effects. Deliver one completion at a time.

## Dispatch admission

With a [batch limit](reference-operations.md#limiting-a-batch-of-actions),
publish only the commands returned by each step. A queued operation already
has an ID in the state. Wait for its command before delivering it.

<code-block lang="text" src="../examples/step/dispatch-limit.re"/>

At 150 ms the reply for 3 admits the request for 5. Both finish before
the reply for 7. The result still starts with 7. Commit the new commands
even when a late settlement refills a successfully closed owner.

## Selecting a command

Use [`wait`](reference-awaitables.md#selecting-a-handle-or-reading-its-result)
to select the original dispatch handle. The host below delivers one
reply to command 0. Reading the selected handle with `await` returns
42 in that same transition.

<code-block lang="text" src="../examples/awaitables/step-selection.re"/>

## Delivering a timer

For the [clock example](reference-time.md#reading-the-clock-after-a-restart),
the first response registers one timer due at 61000. The following steps
use UTC milliseconds.

1. Save the new state and the registration in `StepResponse.timers`
   together. Schedule the timer by `operation_id` and `deadline_millis`
   after commit. Even a timer due immediately needs its own event.
2. Suppose the scheduler observes the firing at 62000 and emits the
   event at 63000. Send the latest state with `timer_fired.operation_id`,
   `timer_fired.fired_at = 62000` and `now_millis = 63000`. Set `fired_at`
   explicitly even for a firing at the epoch.
3. Commit the result and the new timer due at 1000. The host can deliver
   that overdue timer immediately after commit. The example uses 64000
   for both the firing and event times.

A `Resume` or `Tick` cannot fire a timer. The host must submit one
`TimerFired` per registration. A repeated firing with the original ID and
firing time leaves the state unchanged. An early firing, a conflicting
time, an unknown ID or a withdrawn timer causes rejection. Keep the
last accepted state.

Apply `withdrawn_timer_ids` to the scheduler when committing a response.
Cancellation and closure can release timers. Persist the
[timer history](reference-state-format.md#step-protocol) across restarts.

## Delivering a signal

An external sender can submit a [typed approval](reference-operations.md#waiting-up-to-a-day-for-approval)
as soon as the host has stored the execution. A receipt means the host
has the message. It does not mean the program has read it.

1. For an early message, persist a start with `defer_start`. Submit
   `signal_accepted` with the target `execution_id`, a stable `signal_id`,
   the declared channel in `type` and the tagged record in `value`.
   Use the declaring module's qualified name for a linked signal.
2. Commit the returned state **before** replying with `accepted_signal_id`.
   If the host crashes before acknowledging, retry the same ID with
   the same channel and payload. The stored receipt survives consumption
   and execution closure while the execution record is retained.
3. For a deferred start, send `Resume` and commit the new state. Only
   committed receives are eligible. On the JVM, `StepProgram.nextSignal(state)`
   returns a candidate pair or `null`. It checks buffered messages in
   arrival order, skipping channels with no eligible receive. Within
   a channel the oldest message goes to the oldest pending receive.
4. Send `signal_matched` with the chosen `signal_id` and receive
   `operation_id`. Commit consumption, resolution, any resumed code
   and all resulting commands together. Recheck **all** channels before
   selecting another pair. A match can [withdraw another receive](reference-cancellation.md#withdrawing-a-receive-with-two-messages-queued).
   During [reconciliation](reference-recovery.md#signals-during-reconciliation)
   even a different channel can have to wait.

Before acknowledging a new signal, reserve enough nesting depth for
the pending joins this message can reach. Skip one pending receive for
each earlier buffered message on the same channel. A withdrawal can move
the new message to a later receive in that queue. A deeply nested
message that exceeds this limit fails with `TOO_LARGE` and leaves the ID available.
Exceeding the snapshot byte budget returns a resource diagnostic with
disposition `reject`. A join
created after acceptance cannot be checked in advance. It does not
invalidate the receipt. Delivery can still exceed the checkpoint depth
limit, so keep payloads shallow when joining many receives.

Reject unknown executions, mismatched tags, conflicting reuse of an ID
and fresh deliveries after closure. Keep the prior state on rejection.
A new signal must fit the receiver's saved integer limits. For example,
if a 64-bit magnitude limit rejects 2¹⁰⁰ in a nested field, the host
gets a diagnostic at `signal.payload.n` with disposition `reject`.
No message, suspension or ID reservation is committed. A larger host
default after restart does not change this limit. Correct the field
to 42 and retry the unused ID.

See [saved signal state](reference-state-format.md#step-protocol),
the [reference runner](reference-runner.md#sending-an-approval) and
the [Python client](reference-python.md#delivering-a-compiled-signal).

## Starting a child

For a [spawn](reference-spawn.md), commit the parent state and its
`Dispatch` with `is_spawn` set. The operation ID doubles as the child
execution ID. The command carries the function name in `action`, a list
of arguments in parameter order in `argument` and the selected integer
profile in `spawn_profile`.

1. Lock the parent and child records together. Reload the latest intent.
   Recover an existing child by ID. If creation is uncertain, reconcile
   the store before attempting a start.
2. For an eligible, absent child, pass
   `StepProtocol.childStart(parentState, operationId, nowMillis)` to
   the same compiled program. Commit the child's state and commands
   before releasing the locks. Deliver any subsequent events to that
   child using its own state. Include the parent ID when
   [reporting a provider error](reference-step.md#reporting-a-provider-error).
3. Save the terminal outcome. Send the parent a `ChildReported` event
   with the operation ID and exactly one of `value`, `panic_id` or
   `canceled_at`. Supply the child's original value, including any
   failure. The parent applies the wrapper. A provider `Completion`
   cannot resolve a spawn.

Each response lists only new commands. After every commit and on restart,
scan all spawn entries in `StepState.operations`. An empty `reply_digest`
identifies an unresolved operation. Check `cancellation_requested` even
on resolved entries. If set, prevent creation. For a live child, deliver
`Cancel(true)` to its checkpoint and persist the outcome. A cancellation
request alone leaves the handle pending.

The embedding host owns the locks and durable records. Serialize
cancellation with creation. Report cancellation without a child only
after proving absence and durably preventing every later start.
If creation won, recover the original child and use its actual outcome.

### Delivering a child deadline

On each request that can create a child, supply one `ChildTimeout`
per configured target in `StepRequest.child_timeouts`. Set `function`
and a positive `timeout_millis`. A provider with the same name keeps
its own policy. If the policy is invalid, keep the previous state and
retry the same input and event time after correcting the setting.

Persist `Dispatch.timeout_millis` and `deadline_millis` with the intent.
The latter is the creation time plus the timeout. A new setting leaves
this sum unchanged. Deliver a `Tick` with the observed `fired_at` and a
separate delivery clock in `now_millis`. The tick settles all eligible due operations in creation order. Use `excluded_operation_ids` to skip selected operations.
Supply unique operation IDs from this execution in ascending UTF-16
code unit order. An invalid exclusion list rejects the whole tick.
After the owner fails, panics or is canceled, child deadlines become
inactive. An explicit cancellation request on a live owner's child
can still lose to a deadline.

If [the deadline wins](reference-spawn.md#when-a-child-has-a-deadline)
before `ChildReported`, commit the resolution and cancellation flag together.
Keep the child's terminal evidence separately. A report committed first
wins even at the deadline. Deliver language timers with `TimerFired`.

## HTTP commands

A [linked GET](reference-operations.md#http-get) dispatch carries the
action `http.get`, the URL string and `binding_version` equal to `http-v1`.
Configure the [same limits as payments](reference-step.md#payment-commands)
using the family key `http` or the more specific key `http.get`.

Return a record named `http.HttpResponse` for a 2xx reply. For a final
404, deliver an `ActionFailed` with the [typed status error](reference-failures.md#failure-variants).
Sending a 404 in a success record invalidates the reply. A JVM host can
use `HttpBinding.fixture(executionId, operationId, observedAt, url)` for
[deterministic replies](reference-runner.md#local-http-replies).
Pass the observation time in UTC milliseconds. For a malformed response,
`HttpBinding.failure(executionId, operationId, observedAt, reason)` builds
an `InvalidResponse` error inside `ActionFailed`.

Persist the reply with the command identity before delivering it.
Replay the saved reply unchanged after a crash. If the outcome is
unknown, [reconcile it](reference-step.md#reconciling-lost-replies)
before concluding that a deadline expired or starting another attempt.

## Payment commands

A [linked payment action](reference-operations.md#typed-payment-actions)
gives the compiler the argument and result types. Pass the evaluated
record to the provider after committing the dispatch. For the checkout
example, complete the same operation with `payments.Receipt` or
`payments.Declined`. A missing field, a wrong field type or an unrelated
record invalidates the reply. For a provider failure, a JVM host can
use `PaymentBinding.failure` with the execution ID, operation ID,
observation time, full action name and reason.

In `StepRequest.action_timeouts`, key an `ActionTimeout` by `payments`
for the family or by the full action name for one operation. An operation
entry takes precedence as a whole. Omitted settings use these defaults.

| Setting | Default | Accepted values |
| --- | --- | --- |
| `timeout_millis` | 60000 | Positive duration that gives a representable deadline |
| `max_attempts` | 1 | Positive 32-bit total including the first attempt |
| `delay_millis` | 0 | Nonnegative delay between attempts. A positive delay requires 2 through 1024 total attempts. |

The command carries `binding_version` (`payments-v1`), the effective
settings and `deadline_millis`. The external host enforces the delay
and [delivery conditions](reference-recovery.md#retrying-a-command-safely).
A larger budget alone never authorizes a second send.
When the budget runs out before cancellation or timeout, include the
verified family-specific `ActionFailed` in `NoEffect.failure` with the original
operation ID, decision time and complete family error. Keep the attempt
outstanding if that evidence is missing.

If the response contains `invalid_policy`, inspect its family, operation
and setting. Preserve the previous state and original input. Correct
the deployment settings and submit the same event at the original time.
An invalid caller duration instead settles locally with a failure,
without emitting a command.

## Multiple outstanding commands

`dispatch` takes a `String` named `action` and a transferable value
named `argument`. It returns a handle whose result is supplied by the
host. `bodySize(body: Bytes): Int` counts bytes locally without emitting
a command. Give a reply a concrete type before using operations that
need one, such as numeric comparison.

The program below sends two commands before its first wait. The host
completes command 1 first. The program still needs command 0, so that
event leaves the wait unchanged. Once command 0 completes, reading the
saved reply to command 1 takes no further transition.

<code-block lang="text" src="../examples/step/queued-replies.re"/>

The trace uses zero-based positions for readability. A real host sends
the operation ID from each command. Deliver replies against the most
recent state. Reusing the state from the start would lose the early reply.

## Collecting command results

[Awaiting a list](reference-list-await.md) preserves input positions.
The step emits one command for each dispatch. Here two commands fill
three positions. Command 1 settles first. The program still waits for
command 0, whose reply then fills the first two positions.

<code-block lang="text" src="../examples/step/list-await.re"/>

A position in the result is independent of the command index in
the trace. The next program withdraws `a` before the first commit.
Only `b` emits a command, so the trace calls it command 0.
The two positions for `a` share a cancellation ID after restart.

<code-block lang="text" src="../examples/step/list-cancel.re"/>

Both programs wait on individual operation IDs. There is no separate
command for the list. Keep the [saved positions](reference-state-format.md#list-collection)
with the continuation and deliver one reply per transition.

## Joining commands

Use [a join](reference-coordination.md#selecting-the-original-handles)
to wait for multiple dispatches. The host receives one command per
dispatch. The join has its own ID and stays inside the saved state.

<code-block lang="text" src="../examples/step/join.re"/>

Here `wait=join(0,1)` means the execution waits on a join of commands
0 and 1, in that order. Reply 1 arrives first. The join remains pending
until reply 0 arrives. The program then reads 7 from the left handle
and 3 from the right, so the difference is 4. Deliver each reply using
the command ID, even when the checkpoint names the join as its wait.
The runtime updates the join before deciding whether to resume the program.

A flat step join can have up to 48 operands with scalar replies.
Each product pair uses two levels of the checkpoint's nesting budget.
A list or record reply needs room of its own. For pending joins, admission
checks successful replies against the deepest use of each operand.
Admission does not run the program. It reserves the same space even if
the join is never awaited or the last reply would finish the program.
In a flat 48-way join, even a one-field record is too deep for either
of the first two operands. An identical retry of a queued or settled
reply keeps its original admission.
A join formed later can still exceed the limit when saving a checkpoint.
The step then fails before publishing new commands.
Collecting a list reserves two more levels along each path for the list
and its element. A flat join in that list can therefore have at most 47
scalar operands. Repeating the same handle adds no further depth.
The compiler checks known product depths even after an earlier wait.
For larger groups, combine smaller joins in a balanced tree. This changes
the grouping of both the selected handles and the collected values.

## Racing commands

Use `or` to take the first success. The trace below starts two commands
with identical arguments. The checkpoint waits on their race, shown as
`wait=race(0,1)`. The host supplies both replies at the same clock reading.

<code-block lang="text" src="../examples/step/race.re"/>

Command 1 replies first. Command 0 stays eligible and the program
waits for it. Even after the second reply, `wait race` selects command 1.
Send replies against the command IDs and preserve the
[recorded winner](reference-state-format.md) across restarts.

A reply whose type is unknown at compile time can also be a Boolean.
In the following program the provider returns `true`, so `or` short-circuits.

<code-block lang="text" src="../examples/step/boolean-or.re"/>

## Reconciling lost replies

A timer can win a race while the program is still suspended. Suppose
the host sent both commands below and lost both replies. The host
records both outcomes as unknown, even though the program kept only
the first handle.

<code-block lang="text" src="../examples/step/reconcile.re"/>

The host records the timer firing at 2 ms and delivers it at 3 ms.
The timer wins. The program cannot yet read the winner. At 5 ms the
host verifies the first result and delivers it. The second command
still blocks the caller. At 7 ms the host delivers the second verified
result. The caller runs once, sees the original timer winner and reads
the new event clock. It returns `true`.

Here `unknown` lists command indices **before** each event and
`ready` identifies the winner of the suspended race. Keep the saved
decision across a restart. A manual resume or an elapsed deadline
cannot establish whether a provider acted. Follow the
[recovery rules](reference-recovery.md#retrying-a-command-safely)
before sending any command again.

## Withdrawing a command

A [cancellation request](reference-cancellation.md#checking-an-external-action)
can prevent dispatch. The program below creates and cancels a handle
in one transition. The result arrives with an empty command batch.

<code-block lang="text" src="../examples/cancellation/dispatch.re"/>

For a command from a prior transition, the host must establish that
withdrawal is still possible. While holding the journal lock, supply
`Control.withdrawable_operation_ids` (field 7) in sorted order without
duplicates. Include only pending, unsent operations with no competing
attempt or queued outcome. Exclude operations already marked for
cancellation and those settled by this event, including a due tick.
For an earlier cancellation request, confirm non-invocation with a
fenced `NoEffect` verdict. Omit the list if you lack evidence.
The list applies only to this revision. It lets the program withdraw
work if it calls `cancel()`. Listing an ID alone leaves the work pending.

Commit the withdrawal with the new state and prevent any later send.
If a request leaves a command pending, retain its operation ID and
deliver any verified outcome, including a success queued before restart.
See [state formats](reference-state-format.md) for the recorded reason.

## Deciding what to return

The final result and each command argument must be transferable.
Returning a handle directly would leave its operation table behind.
Wait for the result, or end with `unit` when the caller needs no value.
The compiler also checks explicit top-level returns.

### Reporting a provider error

A host can complete a command with a failure. Model that possibility
with `Int | Failure` when a provider normally returns an integer. A
`match` lets the program recover locally. Using `catch return` instead
propagates the failure. A reply with an incompatible data type is a
separate problem. The typed destination rejects it before code can
send a dependent command.

A step host encodes an `ActionFailed` reply in the `failure` field of
`LocalValue`. For [payments](reference-step.md#payment-commands), use
`PaymentBinding.failure`. For [HTTP](reference-step.md#http-commands),
choose the error that describes the reply. Only the runtime can enforce
an action timeout.
For generic `dispatch`, use `ReLangFailure.dispatch` on the JVM with the execution ID,
command operation ID, observation time in milliseconds, action name and reason.
This produces the `dispatch` family with a `DispatchError`. Keep the same
reply for replay. A message alone cannot establish the origin.
For a new failure on an action inside a [child](reference-step.md#starting-a-child),
encode the new value returned by `failure.withParent(parentId)` on the JVM.
This applies to dispatch, payment and HTTP helpers. Other hosts set
`meta.execution.parentExecutionId` to the parent ID from the child state.
An incorrect or missing parent ID causes the step to reject the reply.
Forward an existing failure with its original metadata.

See [failure validation](reference-state-format.md#failure-identity-and-causes)
and the [Python equivalent](reference-python.md#reporting-an-action-failure).

## Identifying the execution

`self.id` identifies the execution. `self.createdAt` stays fixed when
the event clock advances. A root has no parent, so `self.parentId` is
`none`. See [execution identity](reference-state-format.md#execution-identity)
for a module that returns its ID after a reply.

The execution ID also determines the [random sequence](reference-random.md).
Commit `StepState.random_counter` with the rest of the response.
A draw runs inside the step and requires no command or completion event.

A resume event can advance a ready execution, but it does not supply a
missing reply. Here the host resumes once without satisfying the wait.
The final expression compares the original execution identity to the
values after the reply.

<code-block lang="text" src="../examples/step/identity.re"/>

## Choosing a host

The step interface supports linked payments, HTTP GET, joins and races of dispatches.
Step hosts and JVM workers support timers and signals. For generic `request` calls use a [managed worker](reference-operations.md). To try individual replies locally, use the [reference runner](reference-runner.md).
To supply events yourself, see the [JVM worker adapter](reference-worker.md),
[CLI protocol](reference-cli.md#one-event-per-process),
[native embedding](reference-native-builds.md) or [Python](reference-python.md).
