# ReLang Failure Model

**Normative v0.1 draft.** Read this together with the
[canonical specification](relang-spec-v0.1-canonique.md). Type declarations
describe runtime-owned values. Examples in §6 are fragments within functions.

---

## 1. Overview

For a handle of type `*T`, the result of `await` has type `T | Failure`.
Match a failure directly by its concrete variant. The runtime represents action
outcomes, child failures, failed coordination and failed corrections with the same runtime-owned type.
A violated local invariant, such as an integer division by zero, panics the
execution instead. See [Core §3.6](relang-spec-v0.1-canonique.md#36-panic).

Only the runtime constructs these variants. User code may inspect, return and
propagate a failure it receives. There is no user `raise` statement in v0.1.
Expected business outcomes such as a declined payment belong to the successful
domain result. An unavailable payment processor can produce a failure.

---

## 2. Core Types

### 2.1 Runtime-owned Failure

The following declarations describe the runtime schema. Guest code cannot
declare or construct these built-ins. The runtime validates each failure tag,
metadata and payload, including nested failures, on transfer and restore.

```relang program
type Failure =
    ActionFailed
  | ActionTimedOut
  | ActionCanceled
  | FunctionFailed
  | FunctionTimedOut
  | FunctionCanceled
  | FunctionPanicked
  | OrFailed
  | AndFailed
  | CompensationFailed

type FailureMeta {
    id: String
    sourceId: String            // operation ID at this failure boundary
    failedAt: Timestamp
    execution: ExecutionRef
}

type CancellationReason {
    code: String
}

type ActionFailed {
    meta: FailureMeta
    actionType: String              // "http", "grpc", ...
    actionName: String?             // method/operation if known
    actionError: ActionError        // request-level failure after retries/policy
}

type ActionTimedOut {
    meta: FailureMeta
    actionType: String
    actionName: String?
    timeout: Duration
}

type ActionCanceled {
    meta: FailureMeta
    actionType: String
    actionName: String?
    canceledAt: Timestamp
    reason: CancellationReason
}

type FunctionFailed {
    meta: FailureMeta
    functionName: String
    childExecutionId: String
    cause: Failure
}

type FunctionTimedOut {
    meta: FailureMeta
    functionName: String
    timeout: Duration
}

type FunctionCanceled {
    meta: FailureMeta
    functionName: String
    canceledAt: Timestamp
}

type FunctionPanicked {
    meta: FailureMeta
    functionName: String
    childExecutionId: String
    panicId: String                 // the child's durable panic record
}

type OrFailed {
    meta: FailureMeta
    causes: [Failure]               // one per operand, in source order
}

type AndFailed {
    meta: FailureMeta
    cause: Failure                  // the failure that decided the join
}

type CompensationFailed {
    meta: FailureMeta
    original: Failure?
    failures: [CompensationError]
}

type CompensationError {
    operationId: String             // forward operation
    cause: Failure                  // failed correction
}
```

### 2.2 Execution Reference

```relang program
type ExecutionRef {
    executionId: String
    functionName: String?
    parentExecutionId: String?
}
```

### 2.3 Composite Causes

`AndFailed.cause` holds the first recorded branch failure. `OrFailed.causes`
holds the failure of every operand in source order, whatever their resolution
order. The runtime records the composite's identity in `meta.sourceId`.

For example, in `(primary or backup) and inventory`, backup fails first and
primary times out second while inventory is pending.

```text
AndFailed
└── cause  OrFailed
    ├── causes[0]  ActionTimedOut  (primary)
    └── causes[1]  ActionFailed    (backup)
```

Commit the causes with the resolution. They are immutable, so a later inventory
failure cannot change this value. Preserve the nesting of parenthesized
composites and previously bound intermediates. An unparenthesized chain
of one operator creates a single composite. For `a or b or c`, total failure
records three direct causes. For `(a or b) or c`, the first of two causes
is the inner `OrFailed`. For `a and b and c`, only the decisive failure
becomes the cause. Reusing an operand preserves both positions. For
`x = a or a` and `y = x or x`, a failed `y` has two references to the same
`OrFailed` for `x`, each containing the same leaf twice. Sharing immutable
data by identity is compatible with the acyclic cause invariant.

The complete value survives recovery and crosses execution boundaries without
transferring live handles. A composite handle exposes no operand list. Keep the
original handles to inspect branches that are still pending.

### 2.4 Invariants (Normative)

1. `FunctionFailed.cause` is mandatory.
2. Every `meta.sourceId` identifies the originating operation in
   `meta.execution`. Use the action, timer or receive ID for an action
   failure, the parent-side spawn ID for any `Function*` failure, the
   composite ID for `OrFailed` or `AndFailed`, and the compensation
   call ID for `CompensationFailed`.
3. Inline propagation preserves `id`, `sourceId`, `execution` and
   `failedAt`. A wrapper or aggregate gets fresh metadata at its own
   boundary. Preserve the full metadata of each embedded failure.
4. `FunctionFailed.cause` and `AndFailed.cause` each embed one failure.
   `OrFailed.causes` embeds one failure per operand. The causal tree is acyclic.
5. `meta.id` is stable and globally unique. Structural equality includes all
   metadata. Forwarding a failure preserves its identity.
6. `FunctionPanicked.panicId` identifies the panic record of the execution
   named by `childExecutionId`.
7. For `ActionCanceled`, the runtime chooses a reason code as defined in §4.1.
8. `CompensationFailed.failures` is nonempty. For each forward target,
   include one entry per distinct failed correction declared by its handler.
   Several entries can share a forward `operationId`. Each `cause` keeps
   the corrective failure (§4.9). All causes and the optional original
   form acyclic data without handles.
9. The runtime validates these invariants during creation and deserialization.
   Never fabricate a missing source. An older state without an authentic
   source requires explicit compatibility handling before restore or
   dispatch ([Core §3.4](relang-spec-v0.1-canonique.md#34-code-and-snapshot-compatibility)).

---

## 3. Action Families (Language-Level)

Each family defines a closed set of infrastructure and request errors, such
as `HttpError` or `GrpcError`. In the runtime declarations, `ActionError`
stands for the error type selected by the action family.

For `ActionFailed`, `actionError` must belong to the family named by
`actionType`. It describes the request-level error and excludes attempt
telemetry. Check this constraint statically when the family is known at
compile time. Validate at runtime on construction and deserialization.
Reject invalid pairs before exposing them as language values.

---

## 4. Propagation Semantics

### 4.1 Leaf Failure Creation

An action's terminal failure, after any permitted attempts, has one of
three forms.

| Trigger | Variant |
|---|---|
| The family reports an infrastructure or request error | `ActionFailed` with the family-specific `actionError` |
| The runtime enforces an action deadline | `ActionTimedOut` |
| Runtime cancellation takes effect before completion | `ActionCanceled` |

A remote service may report an error even when the runtime never requested
cancellation. Represent such a provider response through the family error
contract. Runtime cancellation uses `ActionCanceled` directly. This also covers
timers and signal receives with `actionType` equal to `"timer"` or `"receive"`.

For `ActionCanceled`, `reason.code` records the request that took effect.

| Code | Source |
|---|---|
| `"requested"` | An explicit host request or a `cancel()` call in the workflow |
| `"compensation"` | A pending registered target was canceled by an explicit compensation request |
| `"parent"` | Cancellation propagated from a parent execution |
| `"owner"` | The owning execution closed as `Failed`, `Canceled` or `Panicked` with outstanding work, or released a local timer or receive |

An action still waiting for a [dispatch slot](relang-spec-v0.1-canonique.md#610-limiting-action-dispatch)
can be withdrawn before it starts. Record `ActionCanceled` and prevent a
later send. Cancellation of dispatched work is best effort. A result
recorded first remains authoritative.
A cancellation request cannot undo a remote side effect. If a dispatched
action has an uncertain outcome, apply the recovery rules in the
[canonical specification](relang-spec-v0.1-canonique.md) before reporting
any definite result.

`Suspended(OutcomeUnknown)` is an execution state. It leaves the affected
action pending. A deadline expiring or a cancellation request arriving
cannot by itself resolve that action as `ActionTimedOut` or `ActionCanceled`.

### 4.2 Handling failures

`!T` and `T | Failure` denote the same union. Evaluate the left operand
of `catch` once. A top-level failure selects the fallback. Every success
passes through unchanged, including `none`. Reject all forms when the
operand cannot fail. An optional alone needs `??` to handle absence.

```relang program
fn status(url: String): !Int {
    let response = await http.get(url) catch return
    return response.status
}

fn statusOr(url: String, default: Int): Int {
    return status(url) catch default
}

fn cachedStatus(url: String): !Int {
    return status(url) catch { failure ->
        if failure is not ActionTimedOut { return failure }
        readCachedStatus(url)
    }
}
```

`e catch return` means `e catch { f -> return f }`. Propagation requires
a context permitting return and a return type admitting that failure.
Infer the alternative if the annotation is omitted. Inside an
[immediate collection lambda](relang-lambdas-proposal.md#86-returning-from-map), check
the failure against the nearest enclosing `fn`. The returning branch
contributes no value to the operation. A named helper returns to the iteration that
called it. A deferred handler cannot exit its defining function.

`wait race catch return` and `await race catch return` both exit the
enclosing function on total failure, preserving the original `OrFailed`.
On success the first expression supplies a handle and the second supplies
its outcome. `await (wait race)` alone keeps failure as a value. See
[ADR 3b.4](design-decisions.md#adr-3b4--preserve-early-return-across-wait-and-await).

In `status`, the binding has the same behavior as this match.

```relang statements
let response = match await http.get(url) {
    f: Failure -> return f
    r: HttpResponse -> r
}
```

A local handler sees the original failure, including identity and causes.
Its last expression supplies a fallback. An explicit `return` in the block
exits the enclosing function. `default` is an ordinary binding. A call such
as `catch readCachedStatus(url)` runs only on failure. Combine the continuing
alternatives as for a `match`. A failure from the fallback passes to the next
handler in source order. The fallback can suspend under the enclosing rules.
See [Core §6.2](relang-spec-v0.1-canonique.md#62-wait-await-and-propagation).

Local invariant violations produce no `Failure`. A panic bypasses every
form of `catch`. Use [safe operators](relang-operators-proposal.md#23-safe-arithmetic)
and `as?` when invalid input should produce `none`.

### 4.3 Inline Function Propagation (`f(...)`)

Inline calls share the caller's execution. If a function explicitly returns
`f` as a value of a declared union such as `Receipt | Failure`, its caller
can inspect that value with `match`. A final expression works the same way,
and so does an early return through `catch return`. All three preserve the original
metadata and causal payload. None creates a wrapper. A panic in an inline
call terminates the shared execution.

### 4.4 Propagation Across Spawn Boundary (`spawn f(...)`)

The child classifies the entry function's result using §4.8. When a child
failure resolves the parent's handle, the parent observes a new
`FunctionFailed` through `await spawn child(...)`. The wrapper's `cause`
holds the child failure, `childExecutionId` identifies that child and
`meta.execution` refers to the parent execution. The wrapper receives a
fresh `meta.id` and the spawn's ID as `meta.sourceId`.

The parent serializes effective cancellation before creation, the child's
reported terminal state and any runtime deadline for the spawn handle.
The first durable resolution of that handle wins, including after recovery.

| First event committed to the parent handle | Parent observes |
|---|---|
| Child reports `Completed(value)` | The returned value |
| Child reports `Failed(f)` | `FunctionFailed` with `cause = f`, even for an `ActionCanceled` cause |
| Cancellation durably prevents child creation | `FunctionCanceled` with the effective cancellation time and the spawn ID |
| Child reports `Canceled` | `FunctionCanceled` |
| Child reports `Panicked(panicId)` | `FunctionPanicked` with that `panicId`. The child stays `Panicked`. |
| Runtime enforces the spawn deadline | `FunctionTimedOut` with the configured timeout |

Before creation, the runtime must prove both that no child exists and
that no outstanding creator can still create one. Commit that exclusion
with cancellation. No child report is necessary. A cancellation request
or negative lookup alone is insufficient. If a child exists, request its
cancellation and keep the ordinary race with its report and the deadline.
See [Core §6.7](relang-spec-v0.1-canonique.md#67-ownership-cancellation-and-observation).

When the deadline wins, commit a best-effort child cancellation request
with the parent's resolution. Prevent any fresh creation attempt. If the
child exists, it can still complete, fail, panic or accept cancellation. Preserve its actual terminal
state for inspection. A late report cannot replace `FunctionTimedOut`.
Conversely, ignore the deadline if a child report already resolved the
handle. An explicit race with `timer` uses §4.5.

### 4.5 Aggregation (`or`)

For `await (a or b or c)`:

1. first success wins,
2. if all fail, runtime returns:
   1. `OrFailed`,
   2. `meta.sourceId = <composed or awaitable id>`,
   3. `causes` with every branch failure in source order.

If one branch succeeds:

1. the language result is the winner value,
2. queued and active losers may still satisfy other expressions,
3. later loser outcomes do not alter the language result.

With a visible source type, `wait race` returns the direct winning handle
or the same `OrFailed` as `await race`. An [`earliest` selection](relang-spec-v0.1-canonique.md#68-selecting-from-a-list)
can win with `none` as its payload. The default counts successes. A
predicate can accept a failed or pending candidate. A selected failure
appears in its list position when collected. Neither a shortfall nor
an individual failure in a list triggers an outer `catch`.

A timer that wins produces its `Timestamp`. An earlier failed branch cannot
win a first-success race. If the task and timer both fail the result is
`OrFailed`. Match this failure separately from timer success.

If an action in the race requires reconciliation, the runtime can still
commit a timer win. The workflow continuation remains suspended while any
`OutcomeUnknown` in the execution is unresolved. Preserve the winner through
recovery and reconciliation. Host cancellation can close the execution
without resuming the continuation. See [the timeout example](relang-actions-proposal.md#71-timeout-pattern-v01-core).

### 4.6 Aggregation (`and`)

For `await (a and b)`:

1. all branches must succeed to produce `(A & B)`,
2. if any branch fails, runtime returns `AndFailed`,
3. `meta.sourceId = <composed and awaitable id>`,
4. the first recorded branch failure resolves the join immediately and
   becomes its `cause`.

Pending siblings may still start or finish. Await an original handle for its
eventual outcome, or call `cancel()` on the composite to request cancellation
of its pending work. Late resolution cannot replace the recorded `AndFailed`. As in §4.5, resolving the join cannot resume
workflow code while the owner is suspended for reconciliation.

### 4.7 Summary: Inline vs Distributed

| Call mode | Execution boundary | Parent-observed failure |
|-----------|--------------------|-------------------------|
| `f(...)` (inline) | none | same failure value |
| `await spawn f(...)` | yes (child execution) | `FunctionFailed` wrapping the child failure in `cause`, or a boundary `FunctionTimedOut`, `FunctionCanceled` or `FunctionPanicked` |

### 4.8 Root Boundary

Apply the same rule to the entry function of a root or a child. Classify
the outermost returned value after selecting the active union alternative.

| How the entry function exits | Terminal state |
|---|---|
| Returns `f` early through `catch return` | `Failed(f)` |
| Returns `f` directly, explicitly or as the final expression | `Failed(f)` |
| Returns any other value `v`, including a record, tuple or list containing failures | `Completed(v)` |
| Panics | `Panicked(panicId)` |

For example, the [approval workflow](README.md#a-first-workflow) ends in
`Failed(f)` when the `f: Failure -> f` arm runs. A batch that returns
`[f]` completes successfully. The host can inspect the terminal state
with `describe`. Only the parent-side observation of a child failure
introduces the wrapper in §4.4.

---

### 4.9 Compensation failures

An explicit [compensation call](relang-spec-v0.1-canonique.md#69-explicit-compensation)
waits for every correction declared by the handlers. For each target,
observe the single returned awaitable or each distinct handle in its
returned list. A failed or effectively canceled forward
operation contributes no correction error. If no correction fails, return
the exact original failure when supplied, otherwise `unit`.

On one or more errors, create a fresh `CompensationFailed`. Its
`meta.sourceId` identifies the compensation call itself, including
when the receiver is a list. Its `original`
holds the supplied failure, or `none` for `compensate()` and `compensateLosers()`.
Order errors by forward target in source order, then by the first
position of each failed handle in the returned list. Several entries can
name the same forward `operationId`. Each `cause` preserves the failure
of the returned handle, including its own metadata and nested causes.
For example, the failure of refund R for charge C during compensation K
has aggregate `meta.sourceId = K`, entry `operationId = C` and
`cause.meta.sourceId = R`. Any original failure keeps its own source.

Returning `[refund, release]` from one handler preserves
both errors if both fail. Returning `[refund and release]` declares one
join. Its `AndFailed` holds only the decisive cause even if the sibling
later fails. The compiler warns about known corrective joins. The
developer chooses which handles to expose independently. See
[ADR 6.4](design-decisions.md#adr-64--preserve-the-original-failure-when-compensating).

```relang statements
let next = payment.compensate(failure)
return (shipment and insurance).compensate(next)
```

If both stages have errors, the outer aggregate keeps the first aggregate
as its `original`. The first aggregate still holds `failure`. Never append
correction errors to an existing `OrFailed` or replace an `AndFailed.cause`.

## 5. Inspection Helpers (Runtime API)

The following optional diagnostic operations use host tooling pseudocode.
They do not define additional source methods.

```text
leaves(failure)               // failures without a cause, in source order
tree(failure)                 // the failure and its nested causes
sourceOperation(ctx, failure.meta.sourceId)  // includes compensation calls
```

An aggregate failure carries its causes. Diagnostics must distinguish a
missing runtime record from a branch that is still pending.

---

## 5.1 Language vs Runtime Diagnostics

`Failure` is the language-level contract and should stay portable/stable.

Boundary (normative):

1. Language-level `Failure` carries semantic failure information used by user code (`match`, propagation, causality).
2. Runtime monitoring carries operational/diagnostic information (attempt timelines, worker/host details, raw exceptions, traces).
3. Attempt-level telemetry is runtime-only and must not be required for language-level pattern matching.

Machine and platform details belong to runtime reporting:

```text
type RuntimeActionAttempt {
    index: Int
    startedAt: Timestamp
    endedAt: Timestamp
    workerId: String?
    error: RuntimeAttemptError?
}

type RuntimeAttemptError =
    RuntimeException
  | RuntimeTimeout
  | RuntimeCanceled
  | RuntimeOther

type RuntimeException {
    typeName: String?
    message: String?
    code: String?
    stack: String?
}

type RuntimeTimeout {
    timeout: Duration?
    code: String?
}

type RuntimeCanceled {
    reason: String?
}

type RuntimeOther {
    code: String?
    message: String?
    raw: Json?
}

type RuntimeFailureReport {
    failureId: String
    actionAttempts: [RuntimeActionAttempt]?
    workerId: String?
    host: String?
    region: String?
    containerId: String?
    traceId: String?
    spanId: String?
    raw: Json?
}
```

Linking rule:

1. reports link to language failures by `report.failureId = failure.meta.id`,
2. detailed reports are optional and cannot change language matching behavior,
3. omit raw payloads by default. Preserve [required runtime observations](relang-spec-v0.1-canonique.md#94-runtime-diagnostics)
   and recovery evidence independently of optional telemetry.

---

## 5.2 Scheduling and Versioning Notes

1. Awaitables have eager logical semantics; runtime scheduling may defer physical start.
2. Scheduling can change which operation wins a race. For a given
   recorded outcome, scheduling cannot change the failure representation.
3. Apply the canonical `codeVersion` check before restoring failures and
   their references. Refusal with `IncompatibleCode` leaves the saved
   execution unchanged. It does not create a language failure.

---

## 6. Examples

### 6.1 Direct Action Failure

```relang statements
let r = await http.get(url)

match r {
    resp: HttpResponse -> handle(resp)
    f: Failure -> match f {
        af: ActionFailed -> {
            log("HTTP action failed")
            log("action error: ${af.actionError}")
        }
        at: ActionTimedOut -> log("Timed out after ${at.timeout}")
        ac: ActionCanceled -> log("Action canceled: ${ac.reason}")
        _ -> log("Other failure")
    }
}
```

### 6.2 Nested Function Propagation

```relang statements
// child() -> ActionFailed (leaf)
// parent() awaits a spawned child and gets FunctionFailed with the leaf as cause.
// grandParent() awaits a spawned parent and gets another FunctionFailed wrapper.

let r = await spawn grandParent()

match r {
    ok: Result -> handle(ok)
    f: FunctionFailed -> {
        log("Parent failure: ${f.meta.id}")
        log("Child failure: ${f.cause.meta.id}")
    }
    other: Failure -> handleFailure(other)
}
```

### 6.3 `or` Aggregation

```relang statements
let r = await (primary() or fallback() or cache())

match r {
    data: Data -> handle(data)
    failed: OrFailed -> {
        log("source: ${failed.meta.sourceId}")
        for cause in failed.causes {
            log("branch failure: ${cause.meta.id}")
        }
    }
    other: Failure -> handleFailure(other)
}
```

---

## 7. Type Signatures

```text
await action()                 : T | Failure
await spawn child()            : T | Failure
await (a and b)                : (A & B) | Failure
await (a or b)                 : A | B | Failure
e catch return                 : T, for e of type !T
e catch fallback               : T, for e of type !T and fallback of type T
target.compensate()            : !Unit
target.compensate(f)           : Failure
race.compensateLosers()        : !Unit
```

---

## 8. Design Rationale

1. **Runtime-owned `Failure` ADT** enables exhaustive matching and avoids invalid runtime combinations.
2. **Boundary wrappers** (`FunctionFailed`) make distributed boundaries explicit while preserving root cause.
3. **Operator failures** (`OrFailed`, `AndFailed`) carry their causes, so a caller can diagnose them after the original handles are gone.
4. **Language/runtime split** keeps request-level action failures in language types and attempt-level telemetry in runtime monitoring.
5. **Stable causal structure** supports snapshot recovery and observability tooling.
6. **Panics stay outside `Failure`** so that a recovery path for an unavailable service cannot hide a programming error.

---

## 9. Summary

| Scenario | Failure Variant | Embedded Data |
|----------|------------------|---------------|
| Action error | `ActionFailed` | family-specific `actionError` |
| Action deadline | `ActionTimedOut` | timeout duration |
| Runtime cancellation of an action, timer or receive | `ActionCanceled` | cancellation time and reason |
| Parent observes failed child | `FunctionFailed` | single child `cause` |
| Spawn timeout | `FunctionTimedOut` | timeout data |
| Child canceled or creation durably prevented | `FunctionCanceled` | spawn ID and cancellation timestamp |
| Parent observes panicked child | `FunctionPanicked` | child execution and panic record IDs |
| `or` all branches fail | `OrFailed` | `causes`, one failure per operand in source order |
| `and` any branch fails | `AndFailed` | `cause`, the first recorded branch failure |
| A correction fails | `CompensationFailed` | Compensation call ID, optional original and ordered errors with repeatable forward IDs |

---

*End of proposal*
