# ReLang awaitable lifecycle

An awaitable has one owner execution. The [execution model](relang-execution-model.md) describes the lifecycle of that execution and the runtime operations for inspecting it. This guide describes the state of a single handle inside its owner.

## 1. States

| State | `isResolved()` | `isSucceeded()` | `isFailed()` | Result of `await t` |
|---|---|---|---|---|
| `Pending` | false | false | false | Suspend until resolution |
| `Succeeded` | true | true | false | Stored success value |
| `Failed` | true | false | true | Stored `Failure` |

A pending handle can reach one terminal state. The runtime persists the transition, result and resolution timestamp before exposing them. Later deliveries cannot replace a terminal result. A pending action with an uncertain external outcome keeps its handle while the runtime reconciles that outcome.

## 2. Read-only inspection

The built-in operations below inspect local state without sending an external request. The signatures use `T` for the success type of the handle.

```text
t.isResolved()  -> Bool
t.isSucceeded() -> Bool
t.isFailed()    -> Bool
t.resolvedAt()  -> Timestamp?
t.data()        -> T?
t.failure()     -> Failure?
```

Any `*T`, including a composite, also exposes immutable `t.id: String` and `t.createdAt: Timestamp`. See [identity and metadata](relang-awaitables-proposal.md#33-identity-and-metadata). [ADR 10.4](design-decisions.md#adr-104--use-properties-for-observation-and-calls-for-coordination) proposes property spelling for the operations above.

- `resolvedAt()` returns `none` while pending. Two handles can share a timestamp, so it does not define completion order.
- `data()` returns the success value on success and `none` otherwise. A successful optional result can itself be `none`. Use `isSucceeded()` to distinguish that case.
- `failure()` returns the recorded failure only in the failed state and `none` otherwise.

## 3. Ordering reads and recovery

The runtime serializes each observation with status transitions. When a read observes a pending handle, it commits the observed result and continuation before executing dependent code. A transition that commits first is visible to the read. A transition that commits later cannot change the value already returned. Two distinct reads may see different states.

```relang statements
let t = http.get(url)
let ready = t.isResolved()
if ready {
    match await t {
        r: HttpResponse -> use(r)
        f: Failure -> handleFailure(f)
    }
} else {
    doOtherWork()
}
```

Consider a crash after a read of `false`.

1. The runtime commits `false` and the continuation of the read. The pending request can resolve before the branch runs.
2. If the worker crashes, the saved observation still selects the `else` branch. A fresh read may now return `true`.
3. If `doOtherWork()` already created another action, the saved creation and continuation let the runtime reuse that handle. [Action recovery](relang-actions-proposal.md#9-durability-of-action-results) governs any unresolved dispatch.

A crash before committing the read can cause the runtime to evaluate it again. In that case no dependent workflow code has run. The recovered read may see a later resolution.

## 4. Cancellation and ownership

Call `t.cancel()` on a handle or `ts.cancel()` on a list to request cancellation. On a composite the request reaches every distinct pending primitive in the graph, even if the composite has already resolved. A cancellation request leaves the handle pending until the runtime records an outcome. The first terminal result wins. A canceled action, timer or receive produces `ActionCanceled`. A canceled child resolves a pending spawn handle with `FunctionCanceled`. A failed child resolves it with `FunctionFailed` and a panicked child with `FunctionPanicked`. If a [spawn deadline](relang-execution-model.md#93-spawn-deadlines) already resolved it with `FunctionTimedOut`, later child outcomes leave the timeout intact.

A composite can resolve before all siblings settle. The remaining operands keep running. Best-effort cancellation never rewrites an already committed outcome. Departure from an inline function does not close the execution. When the owner completes successfully, its pending external actions and children may continue. When it fails, is canceled or panics, the runtime requests their cancellation. Local timers and receives are released in every case. See [ownership](relang-spec-v0.1-canonique.md#67-ownership-cancellation-and-observation).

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

Use `f.meta.id` to look up runtime diagnostics. Matching a language failure requires no access to those reports.

## 6. Summary

Use `await` to consume a result and status reads to inspect it. Checkpoints preserve committed observations, handle references and terminal outcomes. A later read can see progress without changing a previous branch decision.
