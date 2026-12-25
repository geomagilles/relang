# ReLang Failure Model

**Normative v0.1 draft.** Read this together with the
[canonical specification](relang-spec-v0.1-canonique.md). Type declarations
describe runtime-owned values. Examples in §6 are fragments within functions.

---

## 1. Overview

For a handle of type `*T`, the result of `await` has type `T | Failure`.
Match a failure directly by its concrete variant. The runtime represents local
value errors, action outcomes, child failures and failed coordination with the
same sealed type.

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
  | OrFailed
  | AndFailed
  | ValueFailed

type FailureMeta {
    id: String
    sourceId: String?           // awaitable id observed at this failure boundary
    failedAt: Timestamp
    execution: ExecutionRef
}

type ValueFailed : Failure {
    meta: FailureMeta
    operation: String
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

type OrFailed : Failure {
    meta: FailureMeta
}

type AndFailed : Failure {
    meta: FailureMeta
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

### 2.3 Coordination Source and Typed Introspection

`OrFailed` and `AndFailed` carry only metadata. The runtime records the
composite's internal identity in `meta.sourceId`. Keep the composite handle
to inspect its branches with `composed.awaitables()`. This typed helper returns
the original handles in source order, independent of resolution order.

For example, given `a: *A` and `b: *B`, both `(a and b).awaitables()` and
`(a or b).awaitables()` have type `*A & *B`. A fixed chain of three operands
gives three handles as in §6.3. The compiler uses the composition's operand
types, even when equal success types collapse in a union. An arbitrary
`*T` value without a known branch shape does not support this helper.

A direct composition and its inferred, never-reassigned local aliases
retain the branch shape. An explicit type annotation, any reassignment
of that binding, a function parameter, a user function's call result,
a control-flow merge or extraction from a container erases that knowledge.
Reject `awaitables()` on a handle with unknown shape even if the runtime
could identify its branches. Restoring a snapshot preserves the same
static restrictions. Only a known primitive handle supports `id` and
`createdAt`.

A snapshot preserves branch references, including pending siblings. Branch
inspection operates within the owning execution. A failure crossing a spawn
boundary retains its metadata and cause without transferring live handles.

### 2.4 Invariants (Normative)

1. `FunctionFailed.cause` is mandatory.
2. `OrFailed` requires `meta.sourceId != none` (the failed `or` awaitable id).
3. `AndFailed` requires `meta.sourceId != none` (the failed `and` awaitable id).
4. Only `FunctionFailed` embeds a child failure. Failure chains are acyclic.
5. `meta.id` is stable and globally unique. Structural equality includes all
   metadata. Forwarding a failure preserves its identity.
6. `ValueFailed` has `meta.sourceId = none`. Its `operation` is
   `"unwrap"`, `"convert"` or `"arithmetic"` as defined in §4.2.
7. For `ActionCanceled`, the runtime chooses a reason code as defined in §4.1.
8. The runtime validates these invariants during creation and deserialization.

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
| `"requested"` | An explicit runtime cancellation request |
| `"parent"` | Cancellation propagated from a parent execution |
| `"sibling"` | Coordination canceled an outstanding sibling |
| `"owner"` | The owning execution closed with outstanding work |

Cancellation is best effort. A result recorded first remains authoritative.
A cancellation request cannot undo a remote side effect. If a dispatched
action has an uncertain outcome, apply the recovery rules in the
[canonical specification](relang-spec-v0.1-canonique.md) before reporting
any definite result.

`Suspended(OutcomeUnknown)` is an execution state. It leaves the affected
action pending. A deadline expiring or a cancellation request arriving
cannot by itself resolve that action as `ActionTimedOut` or `ActionCanceled`.

### 4.2 Propagation in Same Execution (`!`)

Applying `!` to an existing failure propagates that exact value. In
particular, `await e!` means `(await e)!`. With a static type of
`T? | Failure`, the first `!` removes only the failure alternative. It
preserves `none` as a successful optional result. Applying `!` again to
that optional checks for absence.

- Unwrapping an absent optional creates and propagates `ValueFailed` with
  `operation = "unwrap"`.
- If a fallible `x as T` conversion fails, it returns `ValueFailed` with
  `operation = "convert"`. The forced form `as!` propagates that failure.
  The optional form `as?` returns `none`.
- A signed 64-bit `Int` overflow in addition, subtraction, multiplication,
  unary negation or division propagates `ValueFailed` with
  `operation = "arithmetic"`. Integer division or remainder by zero
  propagates the same variant. For the minimum integer, dividing by
  `-1` overflows while taking the remainder by `-1` yields zero.

Each local failure is fresh and has no source handle. Integer arithmetic
propagates the failure immediately, with no explicit `!` required.
For example, calling `fn divide(d: Int): Int = 1 / d` with zero at the
root ends in `Failed(ValueFailed)`. If the call runs in a child, a parent
observing that failure receives `FunctionFailed` with the original
`ValueFailed` as its `cause`.

### 4.3 Inline Function Propagation (`f(...)`)

Inline calls share the caller's execution. If a function explicitly returns
`f` as a value of a declared union such as `Receipt | Failure`, its caller
can inspect that value with `match`. A final expression works the same way.
Using `!` instead takes the propagation path in §4.2. Both paths preserve
the original `meta.id` and causal payload. Neither creates a wrapper.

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
| Runtime enforces the spawn deadline | `FunctionTimedOut` with the configured timeout |

When the deadline wins, commit a best-effort child cancellation request
with the parent's resolution. The child retains its own lifecycle. It can
still complete, fail or accept cancellation. Preserve its actual terminal
state for inspection. A late report cannot replace `FunctionTimedOut`.
Conversely, ignore the deadline if a child report already resolved the
handle. An explicit race with `timer` uses §4.5.

### 4.5 Aggregation (`or`)

For `await (a or b or c)`:

1. first success wins,
2. if all fail, runtime returns:
   1. `OrFailed`,
   2. `meta.sourceId = <composed or awaitable id>`.

If one branch succeeds:

1. the language result is the winner value,
2. loser failures/cancellations do not alter language result shape,
3. loser operational details may be retained by runtime monitoring.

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
4. the first recorded branch failure resolves the join immediately.

The runtime requests best-effort cancellation of pending siblings. At the
time `AndFailed` becomes visible, a sibling may still be pending. Each handle
returned by `awaitables()` remains inspectable. Await a sibling to obtain
its eventual outcome. Once all branches settle, the handles expose complete
terminal outcomes, including cancellations. Late resolution cannot replace
the recorded `AndFailed`. As in §4.5, resolving the join cannot resume
workflow code while the owner is suspended for reconciliation.

### 4.7 Summary: Inline vs Distributed

| Call mode | Execution boundary | Parent-observed failure |
|-----------|--------------------|-------------------------|
| `f(...)` (inline) | none | same failure value |
| `await spawn f(...)` | yes (child execution) | `FunctionFailed` wrapping the child failure in `cause`, or a boundary `FunctionTimedOut` or `FunctionCanceled` |

### 4.8 Root Boundary

Apply the same rule to the entry function of a root or a child. Classify
the outermost returned value after selecting the active union alternative.

| How the entry function exits | Terminal state |
|---|---|
| Propagates an unhandled failure `f` | `Failed(f)` |
| Returns `f` directly, explicitly or as the final expression | `Failed(f)` |
| Returns any other value `v`, including a record, tuple or list containing failures | `Completed(v)` |

For example, the [approval workflow](README.md#a-first-workflow) ends in
`Failed(f)` when the `f: Failure -> f` arm runs. A batch that returns
`[f]` completes successfully. The host can inspect the terminal state
with `describe`. Only the parent-side observation of a child failure
introduces the wrapper in §4.4.

---

## 5. Inspection Helpers (Runtime API)

The typed `awaitables()` helper in §2.3 belongs to the language.
The following optional diagnostic operations use host tooling pseudocode.
They do not define additional source methods.

```text
root(failure)                 // follow FunctionFailed.cause to the last value
chain(failure)                // current failure and its successive causes
sourceAwaitable(ctx, failure.meta.sourceId)  // if retained in this execution
```

A chain can end at an aggregate. Inspect the corresponding composite to
obtain branch outcomes when available. Diagnostics must distinguish a
missing runtime record from a pending branch.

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

### 6.3 `or` Aggregation via Composed Awaitable Helpers

```relang statements
let raced = primary() or fallback() or cache()
let r = await raced

match r {
    data: Data -> handle(data)
    failed: OrFailed -> {
        let (p & fb & c) = raced.awaitables()
        log("source: ${failed.meta.sourceId}")
        log("primary failure: ${p.failure()}")
        log("fallback failure: ${fb.failure()}")
        log("cache failure: ${c.failure()}")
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
```

---

## 8. Design Rationale

1. **Sealed `Failure` ADT** enables exhaustive matching and avoids invalid runtime combinations.
2. **Boundary wrappers** (`FunctionFailed`) make distributed boundaries explicit while preserving root cause.
3. **Operator failures** (`OrFailed`, `AndFailed`) stay minimal and point to composed awaitable state via `meta.sourceId`.
4. **Language/runtime split** keeps request-level action failures in language types and attempt-level telemetry in runtime monitoring.
5. **Stable causal structure** supports snapshot recovery and observability tooling.

---

## 9. Summary

| Scenario | Failure Variant | Embedded Data |
|----------|------------------|---------------|
| Unwrap, conversion or integer arithmetic failure | `ValueFailed` | operation name |
| Action error | `ActionFailed` | family-specific `actionError` |
| Action deadline | `ActionTimedOut` | timeout duration |
| Runtime cancellation of an action, timer or receive | `ActionCanceled` | cancellation time and reason |
| Parent observes failed child | `FunctionFailed` | single child `cause` |
| Spawn timeout | `FunctionTimedOut` | timeout data |
| Spawn canceled | `FunctionCanceled` | cancellation timestamp |
| `or` all branches fail | `OrFailed` | `meta.sourceId` identifies the composite inspected via `awaitables()` |
| `and` any branch fails | `AndFailed` | `meta.sourceId` identifies the composite with live branch states |

---

*End of proposal*
