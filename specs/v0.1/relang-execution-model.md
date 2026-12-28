# ReLang Execution Model

**Informative v0.1 guide.** The [canonical specification](relang-spec-v0.1-canonique.md)
and [failure model](relang-failures-proposal.md) define the contract.
Examples assume the surrounding application supplies any referenced helpers.
Host operations and testing sketches use text blocks.

## 1. Overview

ReLang resumes a durable orchestration by restoring its last committed state.
An action, timer, signal receive or spawned function returns a handle of type
`Awaitable<T, *T>`. Creating it records a command. `wait t` yields the
original primitive handle or its failure. `await t` yields `T | Failure`.
When either suspends, the runtime commits the entire batch of commands
with the continuation. An available result adds no transaction boundary.
A selection can be decided while its members still have pending outcomes.

Each execution has a single resumable continuation shared by inline calls
and immediate collection lambdas. [Deferred callbacks](design-decisions.md#adr-93--check-effects-through-helpers-and-captured-values)
finish without suspending. A child spawned by a compensation handler has
its own continuation. If an immediate collection body suspends, the
runtime can record other results and refill dispatch slots.
It cannot start a later iteration while that one is waiting. See the
[example with four requests](design-decisions.md#adr-91--allow-ordered-effects-and-suspension-in-map).

An explicit [return through a traversal](design-decisions.md#adr-92--allow-effects-in-immediate-collection-lambdas)
exits the nearest enclosing `fn`. If the return operand suspends, resume
that operand with the same target. Then discard the intervening traversal
frames and partial results. A helper returning to the iteration leaves that
iteration active. A function return alone adds no commit or cancellation.

A spawned function runs as a
child with its own execution identity. Both use the same language-level
failure contract. A panic terminates the execution in which it occurs.

## 2. The Snapshot Model

### 2.1 Checkpoints

Consider a workflow with a dependent second operation.

```relang program
fn example(): Int | Failure {
    let a = await step1() catch return
    let t = step2(a)
    let b = await t catch return
    a + b
}
```

Assume both helpers return fresh action handles and both actions succeed.

1. At the first suspension, commit the command for `step1()` and the wait
   for its result. Dispatch can now begin.
2. Process the first result and resume the workflow. Bind `a`, record the
   command for `step2(a)` and run to `await t`. Commit the first result,
   the second command and the continuation holding `a` and `t` together.
3. Process the second result, bind `b` and commit the sum as the outcome.

If the worker stops during step 2 before commit, the runtime retries that
event from the first checkpoint. No request for `step2` has been sent.
After commit, recovery reuses `t` and its saved inputs, policy and deadline.

Each transaction processes at most one event for this execution. Other
events may queue while workflow code runs. The runtime checks for the next
eligible delivery only after commit. This gives resumed code time to
[withdraw a pending receive](relang-signals-proposal.md#3-delivery-order-and-recovery)
before another signal can match it. A status read observes local state
without opening a new transaction. See the [atomic boundaries](relang-spec-v0.1-canonique.md#91-atomic-boundaries).

With [`tasks.concurrency(n)`](relang-spec-v0.1-canonique.md#610-limiting-action-dispatch),
commit all commands and admit the oldest eligible action by creation
ordinal. Reserve one slot in each applicable group atomically. Skip
blocked actions and repeat until none fit. Each group admits up to its
strictly positive limit. Only the action's terminal result releases all
its reservations, exactly once. Recompute the wait and run any
enabled continuation before admitting replacements. Commit the new
reservations with the event. A still-pending wait allows refill without
running workflow code. A caller that wakes and calls `tasks.cancel()`
can withdraw queued actions before any replacement is sent.

### 2.2 Resume Behavior

Resume validates the saved versions (§6), restores the continuation and
reuses committed results. Local computation since the last durable point
may run again. Output such as a log line may repeat. The runtime never
dispatches a request again for a resolution already committed in the
restored state.

Dispatch or retry only while the operation is pending. A prior committed
cancellation prevents further dispatch, and so does closure of the owner as
`Failed`, `Canceled` or `Panicked`. Work committed before or at successful closure
may continue (§9.2).

| Last known state at a crash | Recovery |
|---|---|
| Creation was never committed | No dispatch was permitted. The expression can run again. |
| Creation was committed and the runtime can prove no earlier worker dispatched or can still dispatch | Respect creation order among eligible actions and reuse all existing reservations. Once admitted, schedule the original operation using its saved inputs and identity. Record the attempt before sending. |
| The provider may have accepted the request but no durable outcome exists | Check the provider for a recorded result. Retry only under the conditions below. |
| Resolution was committed | Restore the saved result or failure, even if the workflow had yet to await it. |

For a payment, the provider may have applied the charge while its reply was
lost. The durable request identity permits correlation. It cannot establish
whether the provider applied the charge. Retry an uncertain operation only
when the provider guarantees deduplication for the original key, payload,
scope and retry window, or the operation is explicitly repeatable. Keep
the same logical identity across attempts. Merely sending a key cannot
guarantee deduplication by the remote service. Respect the attempt limit
captured at creation. Its default is one attempt. On exhaustion, an unknown
outcome still requires reconciliation.

A provider lookup that finds no charge cannot rule out a delayed request.
For example, the original worker may have sent a packet still in transit,
or may resume and send after its replacement checks the account. Blocking
the old worker's local commits cannot prevent either delivery.

Before sending again without deduplication or permission to repeat, obtain
and persist proof that **no prior attempt took effect or can still take
effect**. For example, a provider can atomically invalidate all prior
attempts, reject late submissions under their credentials and confirm
that none took effect. The saved attempt limit and deadline still apply.
If the outcome remains unknown and no safe retry remains, keep the
execution in `Suspended(OutcomeUnknown)` until reconciliation or closure.

This suspension blocks the entire live workflow continuation, even for
a discarded operation. Report the unresolved operation IDs separately
from any committed race winner. Uncertainty discovered after successful
closure belongs to the surviving work and cannot reopen the execution. The
runtime can still record results and timer winners, accept signals, reconcile
requests and accept host cancellation. Once the wait is satisfied, defer
further signal matches and slot refills until the continuation runs or the execution closes.
Persist every unresolved operation ID that blocks progress. On restart,
keep the execution suspended until all such uncertainties clear and its
ordinary wait condition is met.
A committed winner survives this pause. If cancellation closes the
execution, preserve evidence for reconciliation without running workflow
code again.

### 2.3 Recovery by operation

| Operation | Durable evidence and recovery |
|---|---|
| Action | Persist intent before dispatch and resolve once. Physical attempts depend on §2.2 and runtime policy. |
| `spawn` | Use the original creation ordinal (§4.3). Reattach to the child if it exists. Respect any durable exclusion of creation (§9.2). |
| `timer` | Restore the original absolute `fireAt` and resolve an overdue pending timer without adding the duration again. |
| `receive<T>()` | Restore accepted messages and pending receives. Commit consumption together with resolution to avoid delivering the same message twice. |
| `and` / `or` | Restore branch handles and the committed decision, including winner or failure causes. Late sibling completions cannot change it. |
| `await tasks` | Restore input order, repeated positions and committed outcomes. |
| Immediate collection lambda suspended directly or in a helper | Restore the input, position, locals, enclosing bindings, expression and call stack. Restore the result prefix, accumulator or cached keys as appropriate. Reuse earlier outcomes, including inputs that settled before their turn. |
| `concurrency(n)` | Restore creation ordinals, all group memberships and slot owners before dispatch. Preserve reservations across retries and reconciliation. A duplicate result cannot free another slot. |
| `wait` / `earliest` | Restore direct winners, distinct inputs, first positions, count, predicate captures and ordered acceptances. Recheck unaccepted candidates on the next event. Distinguish undecided, `none`, `[]` and selected IDs. |
| `await` after selection | Resume collection of the same handles. Preserve acceptance order, successes and per-item failures even when completions arrive in reverse order. |
| `catch` | Restore the selected fallback, original failure if bound and any partial expression. Reuse an existing backup request. |
| Compensation | Restore the call ID, target and protected IDs, cancellation requests, handlers, each handler’s ordered correction IDs and accumulated errors. Reconcile uncertain sends before another attempt. |

Recovery cost depends on live state, pending work and the storage engine.
Restoring a snapshot avoids executing the entire workflow history. It
provides no fixed upper bound on restore time.

For a handler attached at creation, commit the registration with the
forward intent before dispatch. For a later attachment, persist the
association on the existing operation. Permit one registration per logical
identity across aliases and restarts. A loser-only call requires a resolved
`or` at entry. Check both preconditions before changing state
([Core §6.9](relang-spec-v0.1-canonique.md#69-explicit-compensation)).
Only an explicit compensation call starts recovery of the effects.
Commit its own operation ID, targets and all pending
target cancellations in one transition. Correct known successes and
late successes as they become eligible, even if other targets are still
pending. Store any dispatch groups created inside a handler with the
ordinary action state. Restore their reservations independently of the
forward actions. Apply the same delivery safeguards to the original
action and its correction. See [Core §9.1](relang-spec-v0.1-canonique.md#91-atomic-boundaries).

### 2.4 What Is Captured

A checkpoint retains enough state to restore the current computation.

| Component | Saved form |
|---|---|
| Execution | Identity, creation time, parent reference, lifecycle status and version metadata |
| Continuation | Stack, locals, intermediate values and program counter |
| Observations | Already captured clock values and status reads, logical counters for creation and randomness |
| Awaitables | Identities, creation times, saved inputs, states, results or failures, durable resolution order, composite branch references and decisions, selection captures, ordered acceptances, direct winner identities and collection progress |
| Action dispatch | Group limits, action creation ordinals, memberships, occupied slots and withdrawals |
| Events and timers | Queued events and processing order, absolute deadlines, accepted signal IDs, buffered messages and pending receives |
| Compensation | Call ID, persistent handler associations and data, original failure, target order, protected winners, cancellation and correction progress |

Ordinary data must be serializable recursively. Within an execution, a
handle is a reference into that execution's awaitable table. Two references
to the same pending action still identify one operation after restoration,
including inside a collection such as `[*HttpResponse]`. Store enough
information to reconstruct pending work without serializing host resources
or live Truffle nodes.

The compiler rejects any attempt to send a handle across an execution
boundary, including inside a list, tuple or record passed to a child.
Await it locally and transfer the serializable result instead.

## 3. Functions

### 3.1 Declaration

```relang program
fn double(x: Int): Int {
    x * 2
}

fn triple(x: Int) = x * 3
```

A function can use a block or expression body. The compiler can infer its
return type. See [Functions](relang-functions.md) for additional examples.

### 3.2 Self-Contained (No Scope Capture)

A named function uses its own parameters and local bindings. It cannot
capture a caller's local variable. Pass the required value explicitly
so a child execution can receive its inputs on another worker.

An [immediate collection lambda](design-decisions.md#adr-92--allow-effects-in-immediate-collection-lambdas)
can update the enclosing function's variables. Restore those bindings
along with the active iteration and completed prefix. A `spawn` inside
the body records the arguments to a named function when the command is
created. The child receives those values even if the parent reassigns
a variable before commit. A lambda cannot be a spawn target.

```relang program
fn discount(price: Float, rate: Float): Float = price * rate
```

### 3.3 Calling Modes

An inline call shares the current execution and returns its result directly.

```relang statements
let total = calculateTotal(order.items)
```

A spawned call queues child creation and returns a handle. After commit the child may run on another worker.

```relang statements
let task = spawn processOrder("order-123")
let result = await task catch return
```

### 3.4 Comparison: Inline vs Spawn

| Aspect | `f()` (inline) | `spawn f()` (child) |
|---|---|---|
| Return | The declared type, such as `T \| Failure` | `*T` |
| Identity | Caller's `self.id` | New `self.id` linked by `self.parentId` |
| Failure | The caller receives the original failure as a value and may apply `catch return`. | A failed child resolves a pending spawn handle with `FunctionFailed` and the original failure in `cause`. |
| Panic | Terminates the shared execution | The child becomes `Panicked`. The parent observes `FunctionPanicked`. |
| Suspension | Suspends the caller. Inferred, with no marker at the call. | Creating the child does not wait for it. |
| Inputs | May include local handles | Only transferable data |
| Use case | Helpers, sequential work | Parallelism, distribution |

### 3.5 Execution Model Diagram

```text
spawn call:
    Caller:     ───●───────────●                 ●──────►
                   queue spawn │ await + commit  │ resume
                               ▼                 │
    Spawned:                   ═════════════════►┘

inline call:
    Caller:     ──────[fn runs here]───────────────►
                      (same execution)
```

### 3.6 Parallel Processing

```relang statements
let t1 = spawn processOrder("order-1")
let t2 = spawn processOrder("order-2")
let t3 = spawn processOrder("order-3")
let (r1 & r2 & r3) = await (t1 and t2 and t3) catch return
```

Evaluate operands left to right. Here the three `spawn` calls queue commands.
The single suspension commits all three and the wait for their join. The
same three commands would be submitted if the first wait were `await t1`.
If a helper suspends while evaluating an operand, its checkpoint also saves
earlier operands and the position in the expression.

The scheduler can overlap these children. The result tuple follows source
order. A failed branch yields `AndFailed`, which `catch return` propagates before
destructuring.

## 4. Execution Context (`self`)

### 4.1 Properties

Every execution has access to its context via `self`.

```relang program
fn example(): Info {
    Info(
        id: self.id,
        createdAt: self.createdAt,
        parentId: self.parentId
    )
}
```

| Property | Type | Description |
|---|---|---|
| `self.id` | `String` | Current execution ID |
| `self.createdAt` | `Timestamp` | When this execution was created |
| `self.parentId` | `String?` | Parent execution ID or `none` at the root |

### 4.2 Context Inheritance

```relang program
fn helper(): String = self.id

fn main(): Unit | Failure {
    log(self.id)
    log(helper())          // same ID
    let task = spawn helper()
    let childId = await task catch return
    log(childId)           // new ID
}
```

### 4.3 Execution ID (Idempotency)

The runtime assigns a unique root execution ID. For each new operation it
uses the execution ID and a fresh creation ordinal from a persisted,
per-execution counter. Commit the counter advancement, operation identity,
inputs and continuation together.

For `spawn`, derive a stable child ID from the parent ID and that ordinal.
If delivery remains eligible, the scheduler must create or reattach
to that same child on retry (§9.2). Repeated calls at one source position, such as loop iterations,
receive distinct ordinals. Inline calls share the current counter.

## 5. Time Handling

### 5.1 Wall-Clock Time

`now()` reads the executing machine's UTC clock.

```relang program
fn example(): Duration | Failure {
    let start = now()
    await doWork() catch return
    let end = now()
    end - start
}
```

The difference includes time spent suspended and any wall-clock adjustments.

### 5.2 Resume and Time

```relang program
fn sampleTimes(): Timestamp & Timestamp | Failure {
    let t1 = now()           // 10:00, captured by the next checkpoint
    await action() catch return
    // Worker restarts and the workflow resumes at 10:30.
    let t2 = now()
    (t1 & t2)
}
```

The restored local `t1` still holds 10:00. The new read `t2` sees 10:30.
A clock read that had yet to reach a durable point may be evaluated again.

### 5.3 Timer

```relang statements
let afterDelay = timer(5s)
let atDeadline = timer(deadline)
```

The first timer computes `fireAt = now() + 5s` once at creation. The second
uses the supplied timestamp. Both deadlines persist with the command batch.
[Timers](relang-timers-proposal.md) explains how to distinguish a timer win
from a failed race.

## 6. State Compatibility

### 6.1 Version identity

The runtime assigns an immutable `codeVersion` to the compiled module set,
including linked action signatures and language semantics, and records it
with each execution.
A deployment must retain a mapping from that identity to the corresponding
build. Changed compiled modules require
a new identity. Editing an unexecuted path, inserting code after a checkpoint
or preserving field names grants no exception to the version check.

### 6.2 Resume decisions

| Saved state and available worker | Decision |
|---|---|
| Same `codeVersion` and supported state format | Restore the execution. A pending wait still needs its event. |
| Different `codeVersion` without explicit migration, including an unrelated compiled edit | Refuse resume with `IncompatibleCode` and preserve the original snapshot and execution state. |
| Same `codeVersion`, unsupported or corrupt state | Reject restoration before executing code or dispatching work. Preserve the original state. |

Validate state independently of the build, including failure source IDs,
selection progress, saved handlers, active corrections and surviving
intents. Never invent missing operation IDs. A compatible reader can
support another encoding of the same state. Review source migrations
[separately](design-decisions.md#adr-141--classify-source-changes-independently-of-resume-compatibility).

A refused resume is a runtime response. It cannot become a workflow
`Failure` or overwrite the recorded outcome of an action. Include the
required and offered versions in the diagnostic.

### 6.3 Operating across deployments

Route new executions to the new build. Retain the previous build and its
bindings while live executions or surviving intents depend on them. If a worker refuses a snapshot, use
`describe` to identify the required build and restore that worker version.
Never start a second payment workflow as a substitute for resuming the first.
An explicit migration is a runtime extension. It must create and validate
compatible state before switching builds. v0.1 offers no automatic migration
or portable source annotation that makes a different compiled module set safe.

## 7. Random Numbers

The runtime derives deterministic random values from `self.id` and a logical
counter. It saves the counter and any live results in the snapshot. Restoring
a captured variable consumes no additional random value.

```relang program
fn sample(): Float | Failure {
    let value = random()
    await action() catch return
    value
}
```

## 8. File Structure

### 8.1 File Contents

A `.relang` module contains declarations and explicit imports. Its functions
hold executable statements.

```relang program
// orders.relang
fn processOrder(orderId: String): OrderResult | Failure {
    let order = await fetchOrder(orderId) catch return
    let total = calculateTotal(order.items)
    let payment = await processPayment(order, total) catch return
    OrderResult(orderId: orderId, paymentId: payment.id)
}

fn calculateTotal(items: [Item]): Int {
    items.map { it.price }.sum()
}
```

### 8.2 Starting an Execution

A host can target an entry function with serializable arguments. For example,
the following uses runtime pseudocode.

```text
runtime.start(module="orders", function="processOrder", args=["order-123"])
```

### 8.3 Importing Functions

```relang program
import processOrder, OrderResult from orders

fn submit(): OrderResult | Failure {
    await spawn processOrder("order-123") catch return
}
```

Only public functions are visible to other modules. Callers choose
whether to call inline or spawn.

## 9. Child Executions

### 9.1 Spawning Children

```relang program
fn parent(): Result | Failure {
    let child1 = spawn childFn("arg1")
    let child2 = spawn childFn("arg2")
    let (r1 & r2) = await (child1 and child2) catch return
    combine(r1, r2)
}

fn childFn(arg: String): ChildResult {
    log("Parent: ${self.parentId}")
    process(arg)
}
```

### 9.2 Ownership and cancellation

Every child has its own durable state. The creating execution owns its
outstanding handles. Returning from an inline helper keeps the same owner.

| Owner outcome | Pending external actions and children | Local timers and receives |
|---|---|---|
| `Completed` | May continue | Release |
| `Failed`, `Canceled` or `Panicked` | Request best-effort cancellation | Release |

This lets a workflow end with a fire-and-forget notification.

```relang program
fn completeOrder(order: Order): Unit | Failure {
    await chargeCustomer(order) catch return
    sendConfirmation(order)
    return unit
}
```

`chargeCustomer` stands for an action that reports no business refusal. The
confirmation may be delivered after the order completes, and it can fail
without changing that result. Commit the eligible intent with `Completed`.
After a restart, the runtime continues delivery under the same ID, binding
version, inputs, budget, deadline and dispatch limits. An unsent notification
can start once earlier senders are excluded. If an earlier send may have
reached the provider, apply §2.2. Keep the evidence and report progress by
operation ID even when ordinary logs expire. Never reopen the parent or
invoke an unused handler. The same rules preserve an eligible queued spawn.
See [ADR 13.2](design-decisions.md#adr-132--carry-committed-work-across-successful-parent-closure).

Coordination never requests cancellation of losers or siblings. Call `cancel()`
on a handle, a composite or a list of handles to stop unneeded work.
A committed result remains final. `and` reports `AndFailed` promptly and
leaves queued and active siblings eligible as described in the [failure model](relang-failures-proposal.md).
If the spawn handle is still pending, a child in `Canceled` resolves it
with `FunctionCanceled`. A child in `Failed(f)` resolves it with
`FunctionFailed` carrying `f` in `cause`. A child in `Panicked` resolves it with
`FunctionPanicked`.

Serialize cancellation with child creation under the same stable identity.
Block fresh creation on cancellation. Once the runtime can durably
exclude both an existing child and any future creation by a stale worker,
commit that exclusion and `FunctionCanceled` on the pending spawn handle
together. Its `meta.sourceId` is the spawn ID. No child report is required.
If a creation attempt is uncertain, reconcile under that ID. A lookup
that finds no child alone cannot settle the handle. If creation won, request
cancellation of the existing child. Preserve any earlier terminal result.

### 9.3 Spawn deadlines

A runtime deadline competes with delivery of the child's outcome to the
parent. The first resolution durably committed **on the parent's spawn
handle** wins. A deadline that wins resolves the handle with
`FunctionTimedOut` and requests best-effort child cancellation. Persist
that request with the timeout so recovery can deliver it. A deadline
that loses has no effect.

The child keeps its own execution state. Even if it completes successfully
before the cancellation arrives, `describe(childId)` can show
`Completed(value)` while the parent still sees `FunctionTimedOut`.
A late child report cannot change the parent's saved result. A workflow
timer racing a child uses the ordinary [race rules](relang-timers-proposal.md)
and yields a timestamp if the timer wins.

In particular, a late child booking after `FunctionTimedOut` supplies no
successful value to a compensation handler on the failed spawn handle.
Reconciliation of that child effect remains open. A pending action that
succeeds after a cancellation request is different. Its registered
handler can still run under an explicit compensation request.

## 10. Execution lifecycle and runtime controls

An execution has its own lifecycle, distinct from the state of any one
[awaitable](relang-lifecycle-proposal.md).

| Execution state | Transition |
|---|---|
| `Running` | Start or resume runnable work. An unresolved wait can suspend it. |
| `Suspended(reason)` | Resume only after any wait is satisfied, uncertainty clears and [resource or policy blockers](relang-spec-v0.1-canonique.md#35-execution-lifecycle-and-host-operations) clear. Preserve the start record if the first transition is blocked. |
| `Completed(value)` | The entry function returned a success, possibly containing nested failures. |
| `Failed(failure)` | The entry function returned a failure directly or a failure propagated to the execution boundary. |
| `Canceled` | A runtime cancellation request took effect before another terminal outcome. |
| `Panicked(panicId)` | A local invariant violation terminated the execution. The panic record is durable. |

For a root or a child, inspect the actual returned value. A function
declaring `String | Failure` that returns a matched failure `f` ends in
`Failed(f)`, just as if it had returned `f` early with `catch return`. A batch returning
`[f]` ends in `Completed([f])`. The runtime never searches inside successful
data for failures. An inline helper has no execution boundary, so its
caller can inspect an explicitly returned `f` before deciding how to proceed.

The last four states are terminal. The first durable terminal transition wins
and never waits for external work to settle. A panicked execution is not retried
automatically, and `resume` leaves it closed. Sending a cancellation request alone does
not establish which outcome won. Use `describe` to check the committed state.

The operation names below describe the portable behavior. Wire format,
transport, authorization and management interfaces are runtime-specific.

| Host operation | Observable contract |
|---|---|
| `start(module, function, args)` | Validate the entry point and arguments, durably create a root execution and return its ID. |
| `signal(executionId, signalId, payload)` | Acknowledge durable acceptance. While the execution record is retained, an identical retry receives the same acknowledgement even after termination. Reject conflicting reuse of the ID and new signals for a terminal execution. |
| `cancel(executionId)` | Request best-effort cancellation. Repeated requests cannot reopen an execution or replace a terminal result. |
| `describe(executionId)` | Report identity, code version and committed state. Include suspension reason and outstanding wait IDs while suspended, or the terminal outcome once closed. |
| `resume(executionId)` | Check compatibility, recover the saved continuation and continue when runnable. Report unresolved resource or policy diagnostics. A pending wait remains pending. Refuse an incompatible build without changing the execution. |

The runtime rejects unknown targets. See [Signals](relang-signals-proposal.md)
for delivery, ordering and consumption. A host may request
an execution's cancellation directly. Workflow code can cancel handles it holds
(§9.2). v0.1 excludes general query handlers and a portable API for reading a worker's locals.

Report the execution state, coordination decision and outstanding work
independently. For example, `describe` can show `Completed` while a
notification is waiting for admission, or a timer win while an uncertain
charge blocks the continuation. Show operation IDs, group occupancy,
pending cancellations and compensation progress. Include failure and panic
references where available. Omit raw payloads by default. See
[Core §9.4](relang-spec-v0.1-canonique.md#94-runtime-diagnostics).

## 11. Debugging and Testing

These optional **tooling sketches** use pseudocode. They are outside the
v0.1 language grammar and portable host interface. Run experiments against
isolated copies with simulated effects to avoid contacting live providers.

### 11.1 Checkpoint Inspection

```text
inspect(executionId, checkpointNumber)
```

A debugger can expose the saved variables, program counter, time and pending
operations that a particular runtime retains for inspection.

### 11.2 State Replay (Debug Only)

```text
replayFrom(executionId, checkpoint: 3, overrides: { order: modifiedOrder })
```

Changing inputs deliberately forks the test scenario. Production resume
always uses the committed state of the existing execution.

### 11.3 Checkpoint Testing

```text
test "resume produces same result" {
    let exec = startExecution(myFn, params)
    advanceTo(exec, checkpoint: 2)
    let state = captureState(exec)
    let result1 = completeExecution(exec)
    let resumed = resumeFrom(state)
    let result2 = completeExecution(resumed)
    assert result1 == result2
}
```

Hold clocks, external responses and event order fixed for an equality test.

### 11.4 Failure Injection

```text
test "lost acknowledgement does not cause a second unkeyed charge" {
    let provider = fakeProvider(deduplication: false)
    let exec = startExecution(chargeOnce, provider)
    crashAfterProviderAccepts(exec)
    let resumed = resumeOnFreshWorker(exec)
    assert describe(resumed).state == Suspended(OutcomeUnknown)
    assert provider.chargeCount == 1
}
```

Repeat with guaranteed provider deduplication. Count physical attempts,
provider-side effects and results observed by the workflow separately.

## 12. Best Practices

### 12.1 Checkpoint Frequency

Create independent handles before the first wait to submit their commands
together. Each result gets its own transaction. The first two successes
below leave the join pending. The third resumes the workflow.

```relang program
fn example(): Result | Failure {
    let (a & b & c) = await (step1() and step2() and step3()) catch return
    combine(a, b, c)
}
```

### 12.2 State Size

Measure restore time against captured data and pending operations. A stable,
versioned reference can replace a large object when the runtime can retrieve
the same data after a restart.

```relang program
fn processByReference(): Result | Failure {
    let dataRef = await fetchDataReference() catch return
    let data = await loadData(dataRef) catch return
    process(data)
}
```

## 13. Summary

| Aspect | Behavior |
|---|---|
| Checkpoints | Preserve creation, resolution, suspension and observations that affect continuation. |
| Resume | Restore recorded state. Computation after the last commit may run again. |
| Actions | Reuse recorded outcomes and reconcile uncertain requests. |
| Code changes | Match the saved compiled module identity before restoring. |
| Data | Reconstruct local handle aliases and transfer only serializable, handle-free values across executions. |
| Functions | Call inline or spawn a child with its own identity and state. |
| Panic | Terminate the execution and keep a durable record. |
| Cancellation | Request it explicitly, or on an owner's unsuccessful termination. Late results cannot change a terminal execution. |
