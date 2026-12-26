# ReLang awaitables

An awaitable is a first-class handle to a pending or resolved operation. A handle has type `*T`. Explicitly awaiting it produces a value of type `T | Failure`. See the [canonical draft](relang-spec-v0.1-canonique.md) and [failure model](relang-failures-proposal.md).

## 1. Creation

```relang statements
let request: *HttpResponse = http.get(url)
let child: *User = spawn loadUser(userId)
let pause: *Timestamp = timer(5s)
let approval: *Approval = receive<Approval>()
```

These four lines create handles and queue commands locally. If the next line is `await request`, that suspension submits all four commands together. The runtime commits their identities, inputs and the continuation before dispatch. Scheduling or quotas can delay physical work. Each ID derives from the execution ID and a persistent creation ordinal. A composite has its own ID.

A call used as a statement may discard its handle. `sendEmail(user)` queues the command and moves on, with no diagnostic. The execution still owns the work. Successful closure commits eligible commands even without another wait.

A local list of handles can survive a suspension because the snapshot stores references to the execution's awaitable table. Handles cannot cross a `spawn` or external-action boundary, including inside another value. See [checkpoint eligibility](relang-types-proposal.md#7-checkpoint-eligibility).

## 2. Resolution

```relang statements
let result: HttpResponse | Failure = await request
match result {
    r: HttpResponse -> use(r)
    f: Failure -> handleFailure(f)
}
```

To propagate a failure unchanged, use `await request catch return`. A repeated await observes the same recorded outcome. At an unresolved await the runtime checkpoints before suspension. [Lifecycle](relang-lifecycle-proposal.md) describes the ordering of status reads, resolution and recovery.

## 3. Coordination

| Expression | Handle type | Success | Failure |
|---|---|---|---|
| `*A and *B` | `*(A & B)` | Both values in operand order | `AndFailed` on the first failure |
| `*A or *B` | `*(A \| B)` | First successful value | `OrFailed` when every operand fails |

Both coordination operators evaluate their operands eagerly from left to right. A resolved left handle never skips creation of the right handle. The runtime can overlap their physical work and records resolutions independently of creation order. Boolean `and` and `or` retain their [short-circuit rules](relang-operators-proposal.md).

### 3.1 Waiting for all operands

```relang statements
let joined = t1 and t2 and t3
let (a & b & c) = await joined catch return
```

The result follows [tuple rules](relang-tuples-proposal.md). The first failure resolves the composite as `AndFailed` with that failure in `cause`. Pending siblings keep running and may satisfy another expression that shares them. The original handles expose their outcomes once each sibling settles.

### 3.2 Racing operands

```relang statements
let raced = primary or fallback
match await raced {
    v: Data -> use(v)
    failed: OrFailed -> inspectFailures(failed.causes)
    f: Failure -> handleFailure(f)
}
```

A winner fixes the composite result. Pending losers keep running. Call `raced.cancel()` after the wait to request cancellation. They can still succeed. If both operands have the same success type, the value does not identify its source. To identify a first success, select with `tasks.await(1) { it.isSucceeded() }` and handle `none` when every operand fails (§3.4).

### 3.3 Identity and metadata

Every handle exposes an immutable `id` and `createdAt`, including composites and handles received through a parameter, an annotation or a collection. `==` and `!=` compare handles by logical identity, also after recovery.

```relang statements
let a = fetchUser(42)
let b = fetchUser(42)
let c = a
let same = a == c           // true
let distinct = a != b       // true, two operations
let x = a or b
let y = a or b
let separate = x != y       // true, two compositions
```

```relang program
fn identify(t: *Timestamp): String = t.id
```

A composite handle does not expose its operands. Retain the original handles to inspect branches individually. An aggregate failure carries its [causes](relang-failures-proposal.md#23-composite-causes).

### 3.4 Selecting from a list

Collection `await` suspends until it can return original resolved handles. The [canonical rules](relang-spec-v0.1-canonique.md#68-selection-and-bounded-batches) define counts, ordering and predicates.

```relang statements
let winner = [primary, backup].await(1)[0]
if winner == primary {
    return handlePrimary(await primary)
}
return handleBackup(await backup)
```

| Event sequence | `primary or backup` | `[primary, backup].await(1)` |
|---|---|---|
| Primary succeeds first | Primary value | Primary handle |
| Primary fails, then backup succeeds | Backup value | Failed primary handle, as soon as it resolves |
| Both fail | `OrFailed` | First failed handle |

Pass a predicate to require a business condition. The result becomes optional.

```relang statements
let first = tasks.await(1)
let successes = tasks.await(4) { it.isSucceeded() }
let unanimous = reviews.await { it.data()?.approved ?? false }
```

With five tasks, a second failure leaves at most three possible successes, so `successes` becomes `none` immediately while other tasks are still pending. Results follow durable completion order. Iterate the original list to restore input order.

Selection leaves the other handles pending. To stop listening after the first approval, explicitly cancel the remaining receive before the next suspension.

```relang statements
let waits = [firstApproval, secondApproval]
let winner = waits.await(1)[0]
waits.cancel()
```

When the first approval wakes this code, its delivery and withdrawal of the other receive commit together. Even a second approval already in the inbox remains available for a later receive. A crash before commit retries the first delivery. See [signal delivery](relang-signals-proposal.md#3-delivery-order-and-recovery).

A list that mixes success types, such as a request and a timer, depends on [ADR 10.3](design-decisions.md#adr-103--widen-the-result-type-of-a-handle-without-changing-identity). Use `or` only when first success is the intended policy. A failed request can finish before the timer, yet the timer still wins that race.

### 3.5 Bounded batches

`mapAwait` transforms a list into handles and waits for all of them. An optional `concurrency` limits concurrent work.

```relang statements
let requests = urls.mapAwait(concurrency: 10) { http.get(it) }
for request in requests {
    record(request.id, await request)
}
```

The result holds each distinct handle once in completion order, including unsuccessful operations. `requests[i]` need not correspond to `urls[i]`. See [collections](relang-collections-proposal.md#8-dynamic-batches).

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

An inline helper can return a failure for the caller to inspect. Applying `catch return` propagates it unchanged. At the [execution boundary](relang-execution-model.md#10-execution-lifecycle-and-runtime-controls), a direct failure return and an early return through `catch return` both fail the child. Unless the spawn handle already timed out, the parent observes `FunctionFailed` with that failure in `cause`, `FunctionCanceled` if cancellation closed the child first, or `FunctionPanicked` if the child panicked. A successful batch containing failed items remains a successful child result.

## 6. Recovery

The runtime restores locals, continuation and handle table together. A recorded resolution survives recovery. A request accepted by an external service can still have an uncertain outcome if acknowledgement was lost. Apply the [action recovery rules](relang-actions-proposal.md#9-durability-of-action-results) before dispatching it again.

### 6.1 Compensating a group

```relang statements
let flight = bookFlight(trip).compensateWith { cancelFlight(it.id) }
let hotelA = reserveA(trip).compensateWith { releaseA(it.id) }
let hotelB = reserveB(trip).compensateWith { releaseB(it.id) }
let race = (flight and hotelA) or (flight and hotelB)
let booking = await race catch { f -> return race.compensate(f) }
race.compensateLosers() catch return
return booking
```

If A wins, protect the shared flight and hotel A. Request cancellation of a pending B and correct it if it succeeds anyway. If both branches fail, a successful flight may still need reversing. Full compensation visits all registered effects once, even through failed branches. Neither race resolution nor `catch return` starts compensation.

For a failed join, suppose the car fails at 100 ms while flight and hotel are pending. Calling `group.compensate(f)` requests both cancellations at entry. If the hotel succeeds at 300 ms, start its correction immediately. If the flight fails at 500 ms, skip its handler. Once the hotel correction succeeds, return the original join failure. A failed correction instead yields [`CompensationFailed`](relang-failures-proposal.md#49-compensation-failures).

```relang statements
reservations.compensate(concurrency: 2) catch return
```

This caps active corrections across the list. Pending forward operations consume no slots. Even a limit of one can run a ready correction before an earlier pending target. Use [separate calls](relang-spec-v0.1-canonique.md#69-explicit-compensation) for strict sequencing. Calling `tasks.await().compensate()` would delay cancellation and corrections until the entire list resolved.

## 7. Summary

A handle preserves operation identity within its execution. Use `await` to observe the outcome, `catch return` to propagate failure, `and` for fixed products, `or` for first success and collection `await` for selection.
