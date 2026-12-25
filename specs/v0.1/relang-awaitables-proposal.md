# ReLang awaitables

An awaitable is a first-class handle to a pending or resolved operation. A handle has type `*T`. Explicitly awaiting it produces a value of type `T | Failure`. See the [canonical draft](relang-spec-v0.1-canonique.md) and [failure model](relang-failures-proposal.md).

## 1. Creation

```relang statements
let request: *HttpResponse = http.get(url)
let child: *User = spawn loadUser(userId)
let pause: *Timestamp = timer(5s)
let approval: *Approval = receive<Approval>()
```

The operations start logically at creation. The runtime can defer physical dispatch for scheduling or quota reasons. It first commits the handle, its inputs, its identity and the continuation atomically. Each primitive ID derives from the execution ID and a persistent creation ordinal. A composite has an internal reference for recovery and failure inspection. The explicit annotations above expose only the common handle operations described in [Lifecycle](relang-lifecycle-proposal.md).

A local list of handles can survive a suspension because the snapshot stores references to the execution's awaitable table. Handles cannot cross a `spawn` or external-action boundary, including inside another value. See [checkpoint eligibility](relang-types-proposal.md#7-checkpoint-eligibility).

## 2. Resolution

```relang statements
let result: HttpResponse | Failure = await request
match result {
    r: HttpResponse -> use(r)
    f: Failure -> handleFailure(f)
}
```

To propagate a failure unchanged, use `await request!` or `(await request)!`. A repeated await observes the same recorded outcome. At an unresolved await the runtime checkpoints before suspension. [Lifecycle](relang-lifecycle-proposal.md) describes the ordering of status reads, resolution and recovery.

## 3. Coordination

| Expression | Handle type | Success | Failure |
|---|---|---|---|
| `*A and *B` | `*(A & B)` | Both values in operand order | `AndFailed` on the first failure |
| `*A or *B` | `*(A \| B)` | First successful value | `OrFailed` when every operand fails |

Both coordination operators evaluate their operands eagerly from left to right. A resolved left handle never skips creation of the right handle. The runtime can overlap their physical work and records resolutions independently of creation order. Boolean `and` and `or` retain their [short-circuit rules](relang-operators-proposal.md).

### 3.1 Waiting for all operands

```relang statements
let joined = t1 and t2 and t3
let (a & b & c) = await joined!
```

The result follows [tuple rules](relang-tuples-proposal.md). After a failure, pending siblings receive best-effort cancellation requests. Their handles can still be pending when the composite resolves. The original handles expose complete outcomes once each sibling settles.

### 3.2 Racing operands

```relang statements
let raced = primary or fallback
match await raced {
    v: Data -> use(v)
    failed: OrFailed -> {
        let (first & second) = raced.awaitables()
        inspectFailures(first.failure(), second.failure())
    }
    f: Failure -> handleFailure(f)
}
```

A winner fixes the composite result and triggers best-effort cancellation of pending losers. If both operands have the same success type, the value does not identify its source. Use distinct result records when origin matters, as in [same-type timer races](relang-timers-proposal.md#4-same-type-races).

### 3.3 Introspection and dynamic batches

`AndFailed` and `OrFailed` carry `meta.sourceId` pointing to the composite. Keep the composite handle in scope to call `awaitables()` for its typed tuple of original handles in source order. The helper requires a statically known branch shape.

A direct action, timer, receive or spawn expression has a known primitive handle. A coordination expression has a known composite with a fixed branch shape. Only the former exposes `id` and `createdAt`. Only the latter exposes `awaitables()`. An inferred `let` that is never reassigned preserves this information, including through direct aliases.

```relang statements
let pause = timer(1s)
let alias = pause
let timerId = alias.id
let race = pause or timer(2s)
let (first & second) = race.awaitables()
```

Both `pause` and `race` have type `*Timestamp`. An explicit type annotation, parameter, user function result, control-flow merge or extraction from a container leaves only the common handle operations. Reassignment anywhere in a binding's scope removes the extra information for that binding throughout its scope. These restrictions preserve the underlying handle identity.

```relang
fn identify(t: *Timestamp): String = t.id  // Compile error. The caller could pass a race.
```

```relang
let item = timer(1s)
let id = item.id                  // Compile error. This binding is reassigned below.
item = timer(2s) or timer(3s)
let typed: *Timestamp = timer(1s) or timer(2s)
let parts = typed.awaitables()    // Compile error. The annotation hides branch shape.
```

For a dynamic list, create each handle first and then await each element in a loop. The [batch example](relang-collections-proposal.md#8-dynamic-batches) shows how to retain partial successes. Binary coordination operators take individual handles.

## 4. Timeouts and retries

```relang statements
let winner = await (http.get(url) or timer(5s))
match winner {
    r: HttpResponse -> use(r)
    ts: Timestamp -> onTimeout()
    f: Failure -> handleFailure(f)
}
```

An early request failure leaves the timer eligible to win. If both fail, handle the aggregate failure. The [timer guide](relang-timers-proposal.md) also distinguishes runtime deadlines. Retry policy belongs to the runtime and action family.

## 5. Failure propagation

```relang statements
match await http.get(url) {
    r: HttpResponse -> ok(r)
    f: Failure -> match f {
        af: ActionFailed -> match af.actionError {
            s: HttpStatus -> handleStatus(s.status)
            _ -> handleFailure(f)
        }
        _ -> handleFailure(f)
    }
}
```

An inline helper can return a failure for the caller to inspect. Applying `!` propagates it unchanged. At the [execution boundary](relang-execution-model.md#10-execution-lifecycle-and-runtime-controls), a direct failure return and a propagated failure both fail the child. Unless the spawn handle already timed out, the parent observes `FunctionFailed` with that failure in `cause`, or `FunctionCanceled` if cancellation closed the child first. A successful batch containing failed items remains a successful child result.

## 6. Recovery

The runtime restores locals, continuation and handle table together. A recorded resolution survives recovery. A request accepted by an external service can still have an uncertain outcome if acknowledgement was lost. Apply the [action recovery rules](relang-actions-proposal.md#9-durability-of-action-results) before dispatching it again.

## 7. Summary

A handle preserves operation identity within its execution. Use `await` to observe the outcome, `!` to propagate failure, `and` for fixed products and `or` for first success.
