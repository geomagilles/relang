# ReLang awaitables

An awaitable is a first-class handle to a pending or resolved operation. Its full type is `Awaitable<T, S>`. The short form `*T` hides the source type `S`. With the full type, `wait` gives `!S` for the direct selection. With either type, `await` gives `!T` for the outcome. See the [canonical draft](relang-spec-v0.1-canonique.md) and [failure model](relang-failures-proposal.md).

## 1. Creation

```relang statements
let request: *HttpResponse = http.get(url)
let child: *User = spawn loadUser(userId)
let pause: *Timestamp = timer(5s)
let approval: *Approval = receive<Approval>()
```

These four annotations hide the source type. Omit them to infer `Awaitable<T, *T>` for each primitive producing `T`. These four lines create handles and queue commands locally. If the next line is `await request`, that suspension submits all four commands together. The runtime commits their identities, inputs and the continuation before dispatch. Scheduling or quotas can delay physical work. Each ID derives from the execution ID and a persistent creation ordinal. A composite has its own ID.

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

Use `await request catch return` to propagate failure. With an inferred primitive handle, `wait request catch return` returns the handle itself on success. Both handlers exit the enclosing function on failure. A repeated observation uses the recorded decision. Either prefix can suspend, committing queued commands with the continuation. [Lifecycle](relang-lifecycle-proposal.md) describes the ordering of status reads, resolution and recovery.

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

The result follows [tuple rules](relang-tuples-proposal.md). `wait joined` gives `(t1 & t2 & t3)` on success and the recorded `AndFailed` otherwise. The first failure resolves the composite as `AndFailed` with that failure in `cause`. Pending siblings can still start or finish and may satisfy another expression that shares them. The original handles expose their outcomes once each sibling settles.

### 3.2 Racing operands

```relang statements
let raced = primary or fallback
match await raced {
    v: Data -> use(v)
    failed: OrFailed -> inspectFailures(failed.causes)
    f: Failure -> handleFailure(f)
}
```

A winner fixes the composite result. Pending losers can still start or finish. Call `raced.cancel()` after the wait to request cancellation. They can still succeed. If both operands have the same success type, the value does not identify its source. Use `wait raced` to identify the winner before reading the value.

```relang statements
let winner = wait raced catch return
let usedFallback = winner == fallback
let data = await winner catch return
```

If both providers fail, the first handler returns the race's `OrFailed`
immediately. `await (wait raced) catch return` propagates that same failure.
A successful provider already has its data. Reading it adds no suspension.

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

For `a or (b and (c or d))`, `wait` yields `a`, the original join handle or the outer failure. Keep the inner race to identify C or D. A `*Timestamp` annotation hides the [source type](design-decisions.md#adr-410--type-awaitables-by-result-and-source), so `wait` on that alias is a static error. The alias still supports `await`, status reads and identity comparison. A new race has its own source contract even when its operands hide theirs. An aggregate failure carries its [causes](relang-failures-proposal.md#23-composite-causes).

### 3.4 Selecting from a list

Use `await tasks` to collect every outcome in input order. Use `earliest` to request a specific number of successes or predicate matches. These operations can share the same requests.

```relang statements
let tasks = [a, a, b]
let first = tasks.earliest(1)
let all = tasks.earliest()
let chronological = await all catch return
let preview = await first catch return
let sources = wait first catch return
let positional = await tasks
```

If B fails first, `all` immediately decides `none`. Both `chronological` and `wait all` are `none`. The separate `first` selection keeps waiting. If A then succeeds, `preview` is `[valueA]`, `sources` is `[a]` and `positional` is `[valueA, valueA, failureB]`.

A repeated handle counts once towards a threshold. Omit the count to require all distinct handles to qualify. The default counts successes and signals a shortfall as soon as it is certain. A custom predicate can change its answer on a later event, so a shortfall waits for the final pass with all inputs resolved. Zero selects an empty list. A negative count or one above the distinct size panics at construction.

To race two approvals against a deadline, build both handles before waiting. Here the caller has three distinct review requests.

```relang statements
let quorum = reviews.earliest(2) { it.value()?.approved ?? false }
let deadline = timer(24h)
let race = quorum or deadline
let winner = wait race catch return
if winner == deadline {
    return "escalate"
}
let handles = wait quorum catch return
if handles == none {
    return "impossible"
}
return "approved"
```

Construction records the predicate. Here `wait race` activates it after the timer has been created. On that first pass and after each event while open, test all unaccepted handles, including pending and failed reviews. The predicate must be pure and cannot suspend. Retain the first approval of each identity. A second decline leaves the selection open while the third reviewer is pending. A final shortfall can win the race with `quorum` as the direct winner and `none` as its payload. See the [complete example and recovery rules](design-decisions.md#adr-411--compose-temporal-selections-with-earliest).

```relang statements
let selection = tasks.earliest(2) { not it.isResolved() }
let chosen = wait selection catch return
let collected = await selection catch return
```

When the predicate selects two pending operations, `chosen` is available before `collected`. The latter preserves acceptance order even if the second operation finishes first. If one fails, its failure stays in the corresponding list position. The outer `catch return` sees a successful list. See [the two stages of collection](design-decisions.md#adr-413--wait-for-handles-and-await-their-outcomes).

Selection preserves queued and active work. To stop listening after the first approval, explicitly cancel the remaining receive before the next suspension.

```relang statements
let waits = [firstApproval, secondApproval]
let first = await waits.earliest(1) catch return
waits.cancel()
```

When the first approval wakes this code, its delivery and withdrawal of the other receive commit together. Even a second approval already in the inbox remains available for a later receive. A crash before commit retries the first delivery. See [signal delivery](relang-signals-proposal.md#3-delivery-order-and-recovery).

Combine handles with different results in one list. The [common element type](design-decisions.md#adr-103--widen-the-result-type-of-a-handle-without-changing-identity) preserves each identity and the union of possible results.

```relang statements
let request = fetchUser(id)
let deadline = timer(30s)
let first = [request, deadline].earliest(1)
let winners = wait first catch return
if winners != none {
    if winners[0] == deadline {
        return Timeout
    }
    return await request
}
return Unavailable
```

For a `User` request, `winners` has type `[*(User | Timestamp)]?`. The original request still yields `!User`. Both `or` and `earliest(1)` skip failures while a success is possible. If every candidate fails, `or` yields `OrFailed` and `earliest(1)` yields `none`.

### 3.5 Keeping the input positions

```relang statements
let requests = urls.map { http.get(it) }
let outcomes = await requests
for (index & outcome) in outcomes.enumerate() {
    record(urls[index], requests[index].id, outcome)
}
```

The wait preserves every URL's position, including failures and repeated handles. For [dynamic batches](relang-collections-proposal.md#8-dynamic-batches) where only the outcomes matter, use `await urls.map { http.get(it) }`.

### 3.6 Limiting action dispatch

```relang statements
let pairs = customers.map {
    fetchPrimary(it.id) or fetchBackup(it.id)
}.concurrency(3)
let outcomes = await pairs
```

`concurrency(3)` returns the same list. Up to three distinct external actions can be active across all the races. The runtime admits the oldest eligible action by creation ordinal. A race can start with one operand still queued. If the same action also belongs to another group, it must have room in both. See [overlapping compositions](design-decisions.md#adr-85--validate-and-combine-dispatch-limits). A winner leaves the other operand eligible, even if it has yet to start. Call `pairs.cancel()` to stop pending work when it is safe to do so.

```relang statements
let tasks = urls.map { http.get(it) }.concurrency(3)
let deadline = timer(30s)
let race = tasks.earliest(5) or deadline
let result = await race catch return
race.cancel()
```

Assume at least five distinct requests. A timer needs no action slot. The winner can be five successes, an impossible selection (`none`) or the timer. If the race wakes the caller, `race.cancel()` removes queued actions before the next admission and requests cancellation of active work. See the [refill example](design-decisions.md#adr-83--refill-slots-after-evaluating-the-wait).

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

Register once per operation, including across aliases. To declare multiple corrections, return their handles together (§6.2). A second registration is a compile error when provable and otherwise panics before replacing the first.

The preceding `await` establishes the decision before `compensateLosers()`. A primitive, join, selection or pending race violates this precondition. A provable violation is a compile error. Otherwise it panics before requesting any corrections. A failed race has no protected winner.

If A wins, protect the shared flight and hotel A. Request cancellation of a pending B and correct it if it succeeds anyway. If both branches fail, a successful flight may still need reversing. Full compensation visits all registered effects once, even through failed branches. Neither race resolution nor `catch return` starts compensation.

For a failed join, suppose the car fails at 100 ms while flight and hotel are pending. Calling `group.compensate(f)` requests both cancellations at entry. If the hotel succeeds at 300 ms, start its correction immediately. If the flight fails at 500 ms, skip its handler. Once the hotel correction succeeds, return the original join failure. A failed correction instead yields [`CompensationFailed`](relang-failures-proposal.md#49-compensation-failures).

### 6.2 Limiting actions within one handler

```relang statements
let booking = reservePackage(trip).compensateWith {
    [
        cancelFlight(it.flightId),
        cancelHotel(it.hotelId),
        cancelCar(it.carId)
    ].concurrency(2)
}
```

The handler returns three handles. At most two cancellations can be active at once. If the hotel cancellation fails first, the car can still start. Compensation waits for all three and reports failures in list order.

A handler can also return a single handle. Returning `flight and hotel` or `[flight and hotel]` declares one fail-fast join. The compiler warns that only its decisive failure reaches compensation. Return `[flight, hotel]` to collect both outcomes. This differs from `(flight and hotel).compensate()`, which traverses the original bookings to find both registrations. See [ADR 6.4](design-decisions.md#adr-64--preserve-the-original-failure-when-compensating).

A separate booking has its own group. A limit on the original bookings does not constrain the corrective actions. For a list of bookings, call `bookings.compensate()` to begin cancellation and compensation immediately. Waiting for `await bookings` first would delay both until all the bookings settle. Use [separate calls](relang-spec-v0.1-canonique.md#69-explicit-compensation) for strict sequencing.

## 7. Summary

A handle preserves operation identity within its execution. Use `await` to observe the outcome, `catch return` to propagate failure, `and` for fixed products, `or` for first success, `earliest` for temporal selection and `wait` for direct handles.
