# ReLang Failure Model

**Normative v0.1 draft.** Read this together with the
[canonical specification](relang-spec-v0.1-canonique.md). Type declarations
describe runtime-owned values. Examples in §6 are fragments within functions.

---

## 1. Overview

For a handle of type `*T`, the result of `await` has type `T | Failure`.
Match a failure directly by its concrete variant. The runtime represents action
outcomes, child failures and failed coordination with the same sealed type.
A violated local invariant, such as an integer division by zero, panics the
execution instead. See [Core §3.6](relang-spec-v0.1-canonique.md#36-panic).

Only the runtime constructs these variants. User code may inspect, return and
propagate a failure it receives. There is no user `raise` statement in v0.1.
Expected business outcomes such as a declined payment belong to the successful
domain result. An unavailable payment processor can produce a failure.

---

## 2. Core Types

### 2.1 Sealed Failure ADT

```relang program
sealed type Failure =
    ActionFailed
  | ActionTimedOut
  | ActionCanceled
  | FunctionFailed
  | FunctionTimedOut
  | FunctionCanceled
  | FunctionPanicked
  | OrFailed
  | AndFailed

type FailureMeta {
    id: String
    sourceId: String?           // awaitable id observed at this failure boundary
    failedAt: Timestamp
    execution: ExecutionRef
}

type CancellationReason {
    code: String
}

type ActionFailed : Failure {
    meta: FailureMeta
    actionType: String              // "http", "grpc", ...
    actionName: String?             // method/operation if known
    actionError: ActionError        // request-level failure after retries/policy
}

type ActionTimedOut : Failure {
    meta: FailureMeta
    actionType: String
    actionName: String?
    timeout: Duration
}

type ActionCanceled : Failure {
    meta: FailureMeta
    actionType: String
    actionName: String?
    canceledAt: Timestamp
    reason: CancellationReason
}

type FunctionFailed : Failure {
    meta: FailureMeta
    functionName: String
    childExecutionId: String
    cause: Failure
}

type FunctionTimedOut : Failure {
    meta: FailureMeta
    functionName: String
    timeout: Duration
}

type FunctionCanceled : Failure {
    meta: FailureMeta
    functionName: String
    canceledAt: Timestamp
}

type FunctionPanicked : Failure {
    meta: FailureMeta
    functionName: String
    childExecutionId: String
    panicId: String                 // the child's durable panic record
}

type OrFailed : Failure {
    meta: FailureMeta
    causes: [Failure]               // one per operand, in source order
}

type AndFailed : Failure {
    meta: FailureMeta
    cause: Failure                  // the failure that decided the join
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
composites. An unparenthesized chain of one operator is a single composite with
one cause per operand.

The complete value survives recovery and crosses execution boundaries without
transferring live handles. A composite handle exposes no operand list. Keep the
original handles to inspect branches that are still pending.

### 2.4 Invariants (Normative)

1. `FunctionFailed.cause` is mandatory.
2. `OrFailed` requires `meta.sourceId != none` (the failed `or` awaitable id).
3. `AndFailed` requires `meta.sourceId != none` (the failed `and` awaitable id).
4. `FunctionFailed.cause` and `AndFailed.cause` each embed one failure.
   `OrFailed.causes` embeds one failure per operand. The causal tree is acyclic.
5. `meta.id` is stable and globally unique. Structural equality includes all
   metadata. Forwarding a failure preserves its identity.
6. `FunctionPanicked.panicId` identifies the panic record of the execution
   named by `childExecutionId`.
7. For `ActionCanceled`, the runtime chooses a reason code as defined in §4.1.
8. The runtime validates these invariants during creation and deserialization.

> **Open.** ADR 13.3 proposes requiring `meta.sourceId` on every new failure.
> This draft keeps it optional outside items 2 and 3.

---

## 3. Action Families (Language-Level)

Each family defines a sealed set of infrastructure and request errors, such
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
| `"parent"` | Cancellation propagated from a parent execution |
| `"owner"` | The owning execution closed as `Failed`, `Canceled` or `Panicked` with outstanding work, or released a local timer or receive |

Cancellation is best effort. A result recorded first remains authoritative.
A cancellation request cannot undo a remote side effect. If a dispatched
action has an uncertain outcome, apply the recovery rules in the
[canonical specification](relang-spec-v0.1-canonique.md) before reporting
any definite result.

`Suspended(OutcomeUnknown)` is an execution state. It leaves the affected
action pending. A deadline expiring or a cancellation request arriving
cannot by itself resolve that action as `ActionTimedOut` or `ActionCanceled`.

### 4.2 Propagation in Same Execution (`try`)

`try e` evaluates `e` once. If the result is a failure, it returns that exact
value from the current function. Otherwise it yields the success value. With a
static type of `T? | Failure`, `try` removes only the failure alternative. It
preserves `none` as a successful optional result.

```relang program
fn load(url: String): HttpResponse | Failure {
    let response = try await http.get(url)
    return response
}
```

For this function, the `try` line behaves like the following match.

```relang statements
let response = match await http.get(url) {
    f: Failure -> return f
    r: HttpResponse -> r
}
```

The enclosing function must have a return type that admits the propagated
failure. Reject `try` if it does not, or if the operand cannot fail.

```relang
fn wrong(url: String): HttpResponse {
    return try load(url)   // Compile error. The return type excludes Failure.
}
```

Propagation is explicit. A call that returns `T | Failure` yields that union to
its caller, which may match, store, return, discard or propagate it.

Local invariant violations create no `Failure`. An integer overflow, a zero
integer divisor, an invalid list position, a failed `as` conversion and `!` on
`none` panic. `try` cannot intercept a panic. The [safe operators](relang-operators-proposal.md#23-safe-arithmetic)
and `as?` return `none` where invalid input is expected.

### 4.3 Inline Function Propagation (`f(...)`)

Inline calls share the caller's execution. If a function explicitly returns
`f` as a value of a declared union such as `Receipt | Failure`, its caller
can inspect that value with `match`. A final expression works the same way,
and so does an early return through `try`. All three preserve the original
`meta.id` and causal payload. None creates a wrapper. A panic in an inline
call terminates the shared execution.

### 4.4 Propagation Across Spawn Boundary (`spawn f(...)`)

The child classifies the entry function's result using §4.8. When a child
failure resolves the parent's handle, the parent observes a new
`FunctionFailed` through `await spawn child(...)`. The wrapper's `cause`
holds the child failure, `childExecutionId` identifies that child and
`meta.execution` refers to the parent execution. The wrapper receives a
fresh `meta.id`.

The parent serializes the child's reported terminal state and any runtime
deadline for the spawn handle. The first durable resolution of that handle
wins, including after recovery.

| First event committed to the parent handle | Parent observes |
|---|---|
| Child reports `Completed(value)` | The returned value |
| Child reports `Failed(f)` | `FunctionFailed` with `cause = f`, even for an `ActionCanceled` cause |
| Child reports `Canceled` | `FunctionCanceled` |
| Child reports `Panicked(panicId)` | `FunctionPanicked` with that `panicId`. The child stays `Panicked`. |
| Runtime enforces the spawn deadline | `FunctionTimedOut` with the configured timeout |

When the deadline wins, commit a best-effort child cancellation request
with the parent's resolution. The child retains its own lifecycle. It can
still complete, fail, panic or accept cancellation. Preserve its actual terminal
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
2. pending losers keep running and may still satisfy other expressions,
3. later loser outcomes do not alter the language result.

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

Pending siblings keep running. Await an original handle to obtain its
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
| Returns `f` early through `try` | `Failed(f)` |
| Returns `f` directly, explicitly or as the final expression | `Failed(f)` |
| Returns any other value `v`, including a record, tuple or list containing failures | `Completed(v)` |
| Panics | `Panicked(panicId)` |

For example, the [approval workflow](README.md#a-first-workflow) ends in
`Failed(f)` when the `f: Failure -> f` arm runs. A batch that returns
`[f]` completes successfully. The host can inspect the terminal state
with `describe`. Only the parent-side observation of a child failure
introduces the wrapper in §4.4.

---

## 5. Inspection Helpers (Runtime API)

The following optional diagnostic operations use host tooling pseudocode.
They do not define additional source methods.

```text
leaves(failure)               // failures without a cause, in source order
tree(failure)                 // the failure and its nested causes
sourceAwaitable(ctx, failure.meta.sourceId)  // if retained in this execution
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

sealed type RuntimeAttemptError =
    RuntimeException
  | RuntimeTimeout
  | RuntimeCanceled
  | RuntimeOther

type RuntimeException : RuntimeAttemptError {
    typeName: String?
    message: String?
    code: String?
    stack: String?
}

type RuntimeTimeout : RuntimeAttemptError {
    timeout: Duration?
    code: String?
}

type RuntimeCanceled : RuntimeAttemptError {
    reason: String?
}

type RuntimeOther : RuntimeAttemptError {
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
2. runtime diagnostics are optional and must not change language matching behavior,
3. runtimes may retain or redact diagnostics independently of language semantics.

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
try e                          : T, for e of type T | Failure
```

---

## 8. Design Rationale

1. **Sealed `Failure` ADT** enables exhaustive matching and avoids invalid runtime combinations.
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
| Spawn canceled | `FunctionCanceled` | cancellation timestamp |
| Parent observes panicked child | `FunctionPanicked` | child execution and panic record IDs |
| `or` all branches fail | `OrFailed` | `causes`, one failure per operand in source order |
| `and` any branch fails | `AndFailed` | `cause`, the first recorded branch failure |

---

*End of proposal*
