# ReLang awaitable lifecycle

An awaitable has one owner execution. The [execution model](relang-execution-model.md) describes the lifecycle of that execution and the runtime operations for inspecting it. This guide describes the state of a single handle inside its owner.

## 1. States

| State | `isResolved()` | `hasSucceeded()` | `hasFailed()` | Result of `await t` |
|---|---|---|---|---|
| `Pending` | false | false | false | Suspend until resolution |
| `Succeeded` | true | true | false | Collect the committed selection, waiting for pending members if necessary |
| `Failed` | true | false | true | Stored `Failure` |

A pending handle can reach one terminal state. The runtime commits the decision, its value or selected identities and the resolution timestamp with the resulting workflow state. Later deliveries cannot replace a terminal result. A pending action with an uncertain external outcome keeps its handle while the runtime reconciles that outcome.

## 2. Read-only inspection

The built-in operations below inspect local state without sending an external request. The signatures use `T` for the success type of the handle.

```text
t.isResolved()   -> Bool
t.hasSucceeded() -> Bool
t.hasFailed()    -> Bool
t.resolvedAt()   -> Timestamp?
t.value()        -> T?
t.failure()      -> Failure?
```

Any `*T`, including a composite, also exposes immutable `t.id: String` and `t.createdAt: Timestamp`. See [identity and metadata](relang-awaitables-proposal.md#33-identity-and-metadata). [ADR 10.4](design-decisions.md#adr-104--keep-immutable-metadata-fields-and-snapshot-methods) reserves fields for immutable metadata and methods for fresh observations.

- An action [waiting for a dispatch slot](relang-spec-v0.1-canonique.md#610-limiting-action-dispatch) is pending. Its `createdAt` stays fixed when it gets a slot.
- `resolvedAt()` returns `none` while pending. Two handles can share a timestamp, so it does not define completion order.
- `value()` returns the success value when available and `none` otherwise. Even on success, the payload may be absent or still being collected.
- `failure()` returns the recorded failure only in the failed state and `none` otherwise.

For `t: Awaitable<T, S>`, `wait t` can suspend until a decision exists. It returns the [direct selection](design-decisions.md#adr-412--select-direct-operands-of-nested-compositions) or the recorded failure. A successful selection can return `none` for an unmet threshold or a list of accepted handles. Some members can still be pending. `isResolved()` describes the decision, while `await t` waits for the payload too. This distinction also applies to a race or join containing the selection.

## 3. Ordering reads and recovery

A read observes the current transaction's state. It submits no commands and lets no other event run. A saved observation survives suspension even when the handle resolves later.

```relang statements
let t = http.get(url)
let ready = t.isResolved()
await t
record(ready, t.isResolved())
```

The first read returns `false` because the request is still queued locally. At `await t` the runtime commits the request, `ready` and the continuation. A crash before commit can repeat the read without sending a request. After commit, [action recovery](relang-actions-proposal.md#9-durability-of-action-results) reuses the saved request. On resumption, `record` receives `false` and `true` for either a success or a failure.

## 4. Cancellation and ownership

Call `t.cancel()` on a handle or `ts.cancel()` on a list to request cancellation. On a composite the request reaches every distinct pending primitive in the graph, even if the composite has already resolved. A cancellation request leaves the handle pending until the runtime records an outcome. The first terminal result wins. A canceled action, timer or receive produces `ActionCanceled`. A canceled child resolves a pending spawn handle with `FunctionCanceled`. A failed child resolves it with `FunctionFailed` and a panicked child with `FunctionPanicked`. If a [spawn deadline](relang-execution-model.md#93-spawn-deadlines) already resolved it with `FunctionTimedOut`, later child outcomes leave the timeout intact.

Before child creation, the runtime can resolve a pending spawn as `FunctionCanceled` without a child report once it has durably prevented creation, including by earlier workers. A request alone is insufficient. If the child exists, cancel it under the ordinary [ownership rules](relang-execution-model.md#92-ownership-and-cancellation).

A composite can resolve before all siblings settle. Its remaining operands can still start or finish. Canceling a pending local receive withdraws it before the next [signal match](relang-signals-proposal.md#3-delivery-order-and-recovery). A cancellation withdraws actions still waiting for a slot before refill. Cancellation of dispatched actions remains best effort. A committed outcome never changes.

Departure from an inline function does not close the execution. When the owner completes successfully, its pending external actions and children may continue. When it fails, is canceled or panics, the runtime requests their cancellation. Local timers and receives are released in every case. See [ownership](relang-spec-v0.1-canonique.md#67-ownership-cancellation-and-observation).

An explicit [compensation request](relang-spec-v0.1-canonique.md#69-explicit-compensation)
cancels only pending registered targets on a best-effort basis. It can start
a separate correction when one succeeds despite cancellation. A correction
has its own identity and never rewrites the original outcome. Registration
alone schedules nothing at closure.

## 5. Diagnostics

```relang statements
let task = spawn processOrder(orderId)
match task.failure() {
    f: Failure -> log(f.meta.id)
    none -> continueWork()
}
```

Use `f.meta.id` to look up the failure and `f.meta.sourceId` to identify its originating operation. Matching a language failure requires no access to those reports.

## 6. Summary

Use `wait` to identify selected handles, `await` to collect their outcomes and status reads for a nonblocking snapshot. Checkpoints preserve committed observations, handle references and terminal outcomes. A later read can see progress without changing a previous branch decision.
