# ReLang Failure Model

*Error Data Model for Durable Execution and Propagation*

---

## 1. Overview

In ReLang, every `await` returns either success data or a `Failure` value:

```relang
await expr : T | Failure
```

The model must represent:

1. Leaf failures (an action failed),
2. Propagated failures (a parent await observes child failure),
3. Aggregated failures for coordination operators (`or`, `and`).

The key requirement is to preserve **causality** without ambiguity, especially for nested function chains.

---

## 2. Core Types

### 2.1 Sealed Failure ADT

```relang
sealed type Failure =
    ActionFailed
  | ActionTimedOut
  | ActionCanceled
  | FunctionFailed
  | FunctionTimedOut
  | FunctionCanceled
  | OrFailed
  | AndFailed

type FailureMeta {
    id: String
    sourceId: String?           // awaitable id observed at this failure boundary
    failedAt: Timestamp
    execution: ExecutionRef
}

type ActionFailed : Failure {
    meta: FailureMeta
    actionType: String              // "http", "db", "grpc", ...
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

```relang
type ExecutionRef {
    executionId: String
    functionName: String?
    parentExecutionId: String?
}
```

### 2.3 Coordination Source and Typed Introspection

`OrFailed` and `AndFailed` intentionally do not embed branch payloads.
Branch states are introspected from the composed awaitable referenced by `FailureMeta.sourceId`.

Typed helper contract on composed awaitables:

```relang
awaitables : *(T1 op T2 ... op Tn) -> (*T1 & *T2 & ... & *Tn) // op in {and, or}
```

### 2.4 Invariants (Normative)

1. `FunctionFailed.cause` is mandatory.
2. `OrFailed` requires `meta.sourceId != none` (the failed `or` awaitable id).
3. `AndFailed` requires `meta.sourceId != none` (the failed `and` awaitable id).
4. Leaf failures (`ActionFailed`, `ActionTimedOut`, `ActionCanceled`, `FunctionTimedOut`, `FunctionCanceled`) have no embedded child failures.
5. Failure graphs are acyclic.
6. `meta.id` is stable and globally unique.

---

## 3. Action Families (Language-Level)

Each action family defines a sealed error family (`HttpError`, `DbError`, `GrpcError`, etc.).

Contract:

1. If failure is `ActionFailed`, then `actionError` belongs to the `actionType` error family set.
2. `actionError` is request-level/semantic and excludes runtime attempt telemetry.
3. The `actionType`/`actionError` constraint is enforced, not advisory:
   1. statically when action family is known at compile time,
   2. otherwise by runtime validation at failure construction/deserialization boundaries.
4. Invalid pairs (`actionType` vs `actionError` variant) are rejected and must not be exposed as language-level `Failure` values.

---

## 4. Propagation Semantics

### 4.1 Leaf Failure Creation

When an external action fails terminally, runtime creates a leaf `Failure`:

1. failure is `ActionFailed`, `ActionTimedOut`, or `ActionCanceled`,
2. no child failures are embedded.

### 4.2 Propagation in Same Execution (`!`)

`x!` propagates the same `Failure` value upward in the current execution.  
No wrapping is introduced by `!` alone.

### 4.3 Inline Function Propagation (`f(...)`)

For an inline function call:

1. Caller and callee share the same execution context,
2. no distributed boundary is crossed,
3. propagated failures remain the same failure value (same `id`, same causal payload),
4. no `FunctionFailed` wrapper is created.

This keeps local/in-process propagation transparent.

### 4.4 Propagation Across Spawn Boundary (`spawn f(...)`)

If child execution returns `Failure`, parent `await spawn child(...)` yields a new wrapping failure:

1. parent failure is `FunctionFailed`,
2. parent `cause = <child failure>`,
3. parent `meta.execution = parent execution ref`.

This makes the cross-execution boundary explicit while preserving the original root cause.

### 4.5 Aggregation (`or`)

For `await (a or b or c)`:

1. first success wins,
2. if all fail, runtime returns:
   1. `OrFailed`,
   2. `meta.sourceId = <composed or awaitable id>`.

If one branch succeeds:

1. the language result is the winner value,
2. loser failures/cancellations do not alter language result shape,
3. loser operational details remain available via runtime observability.

### 4.6 Aggregation (`and`)

For `await (a and b)`:

1. all branches must succeed to produce `(A & B)`,
2. if any branch fails, runtime returns `AndFailed`,
3. `meta.sourceId = <composed and awaitable id>`,
4. branch terminal states are derived from the composed awaitable via helpers.

Runtime may still cancel sibling branches eagerly for efficiency, but the returned `AndFailed` must preserve complete branch outcomes.

### 4.7 Summary: Inline vs Distributed

| Call mode | Execution boundary | Parent-observed failure |
|-----------|--------------------|-------------------------|
| `f(...)` (inline) | none | same failure value |
| `await spawn f(...)` | yes (child execution) | `FunctionFailed` wrapping child failure in `cause` |

### 4.8 Root Boundary

At root execution boundary:

1. an unhandled `Failure` terminates execution as `Failed(Failure)`,
2. no out-of-model exception is required for language semantics.

---

## 5. Inspection Helpers (Runtime API)

To make nested failures easy to consume, runtime should expose helpers:

```relang
failure.root()           // deepest single-cause leaf
failure.chain()          // [current, cause, cause.cause, ...]
failure.leafFailures()   // all leaves from any nested structure
failure.sourceId()       // awaitable id captured at this failure boundary
failure.sourceAwaitable(ctx) // best-effort awaitable resolution by sourceId

composed.awaitables()       // typed tuple of child awaitables for and/or
composed.firstFailureIndex() // for and; derived from child awaitables
```

These helpers avoid hand-written recursive traversal in user code.

---

## 5.1 Language vs Runtime Diagnostics

`Failure` is the language-level contract and should stay portable/stable.

Boundary (normative):

1. Language-level `Failure` carries semantic failure information used by user code (`match`, propagation, causality).
2. Runtime monitoring carries operational/diagnostic information (attempt timelines, worker/host details, raw exceptions, traces).
3. Attempt-level telemetry is runtime-only and must not be required for language-level pattern matching.

Machine and platform details belong to runtime reporting:

```relang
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

1. reports link to language failures by `failureId`,
2. runtime diagnostics are optional and must not change language matching behavior,
3. runtimes may retain or redact diagnostics independently of language semantics.

---

## 5.2 Scheduling and Versioning Notes

1. Awaitables have eager logical semantics; runtime scheduling may defer physical start.
2. Failure shape observed by user code must remain identical regardless of scheduling strategy.
3. Resume safety requires code-version compatibility policy at runtime (`codeVersion` and explicit migration for breaking changes).

---

## 6. Examples

### 6.1 Direct Action Failure

```relang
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

```relang
// child() -> ActionFailed (leaf)
// parent() await spawn child() -> FunctionFailed(cause=leaf)
// grandParent() await spawn parent() -> FunctionFailed(cause=FunctionFailed(...))

let r = await spawn grandParent()

match r {
    ok: Result -> ok
    f: Failure -> {
        let root = f.root()
        log("Top failure: ${f}")
        log("Root failure: ${root}")  // typically ActionFailed/ActionTimedOut/ActionCanceled
    }
}
```

### 6.3 `or` Aggregation via Composed Awaitable Helpers

```relang
let raced = primary() or fallback() or cache()
let r = await raced

match r {
    data: Data -> data
    f: Failure -> match f {
        all: OrFailed -> {
            let (p & fb & c) = raced.awaitables()
            log("source: ${all.sourceId()}")
            log("primary status: ${p.status()}")
            log("fallback status: ${fb.status()}")
            log("cache status: ${c.status()}")
        }
        _ -> raise f
    }
}
```

---

## 7. Type Signatures

```relang
await action()                 : T | Failure
await spawn child()            : T | Failure
await (a and b)                : (A & B) | Failure
await (a or b)                 : A | B | Failure
```

---

## 8. Design Rationale

1. **Sealed `Failure` ADT** enables exhaustive matching and avoids invalid runtime combinations.
2. **Boundary wrappers** (`FunctionFailed`) make distributed boundaries explicit while preserving root cause.
3. **Operator failures** (`OrFailed`, `AndFailed`) stay minimal and point to composed awaitable state via `sourceId`.
4. **Language/runtime split** keeps request-level action failures in language types and attempt-level telemetry in runtime monitoring.
5. **Stable causal structure** supports snapshots, replay, and observability tooling.

---

## 9. Summary

| Scenario | Failure Variant | Embedded Data |
|----------|------------------|---------------|
| Leaf action error | `ActionFailed` / `ActionTimedOut` / `ActionCanceled` | action-level details (`ActionError`); attempts in runtime monitoring |
| Parent observes failed child | `FunctionFailed` | single child `cause` |
| Spawn timeout | `FunctionTimedOut` | timeout data |
| Spawn canceled | `FunctionCanceled` | cancellation timestamp |
| `or` all branches fail | `OrFailed` | `sourceId` to composed awaitable; branches read via `awaitables()` |
| `and` any branch fails | `AndFailed` | `sourceId` to composed awaitable; branches/first failure read via helpers |

---

*End of proposal*
