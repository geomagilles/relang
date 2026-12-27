# ReLang awaitables

An awaitable is a first-class handle to a pending or resolved operation. Its full type is `Awaitable<T, S>`. The short form `*T` hides the source type `S`. Explicitly awaiting it produces a value of type `T | Failure`. See the [canonical draft](relang-spec-v0.1-canonique.md) and [failure model](relang-failures-proposal.md).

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

The result follows [tuple rules](relang-tuples-proposal.md). With inferred primitive handles, `joined.selected()` gives `(t1 & t2 & t3)` on success and `none` otherwise. The first failure resolves the composite as `AndFailed` with that failure in `cause`. Pending siblings can still start or finish and may satisfy another expression that shares them. The original handles expose their outcomes once each sibling settles.

### 3.2 Racing operands

```relang statements
let raced = primary or fallback
match await raced {
    v: Data -> use(v)
    failed: OrFailed -> inspectFailures(failed.causes)
    f: Failure -> handleFailure(f)
}
```

A winner fixes the composite result. Pending losers can still start or finish. Call `raced.cancel()` after the wait to request cancellation. They can still succeed. If both operands have the same success type, the value does not identify its source. For primitive requests whose sources are visible, `raced.selected() == primary` identifies a primary success. If both fail, the race yields `OrFailed` and `raced.selected()` is `none`.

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

`selected()` reads the successful sources recursively without waiting. For `a or (b and (c or d))` the possibilities on success are `a`, `(b & c)` and `(b & d)`. The [source type](design-decisions.md#adr-410--type-awaitables-by-result-and-source) must be visible to call the method. An annotation such as `*Timestamp` hides it while preserving identity and status. Retain the original handles to inspect branches individually. An aggregate failure carries its [causes](relang-failures-proposal.md#23-composite-causes).

### 3.4 Selecting from a list

Use `await tasks` to collect every outcome in input order. Use `earliest` to request a specific number of qualifying successes in durable order. These operations can share the same requests.

```relang statements
let tasks = [a, a, b]
let first = tasks.earliest(1)
let all = tasks.earliest()
let chronological = await all catch return
let preview = await first catch return
let sources = first.selected()
let positional = await tasks
```

If B fails first, `all` immediately decides `none`. Both `chronological` and `all.selected()` are `none`. The separate `first` selection keeps waiting. If A then succeeds, `preview` is `[valueA]`, `sources` is `[a]` and `positional` is `[valueA, valueA, failureB]`.

A repeated handle counts once towards a threshold. Omit the count to require all distinct handles to succeed. Every form yields the requested number of values or `none` as soon as the threshold becomes impossible. Zero selects an empty list. A negative count or one above the distinct size panics at construction.

To race two approvals against a deadline, build both handles before waiting. Here three distinct primitive review requests retain their inferred source type.

```relang statements
let quorum = reviews.earliest(2) { it.data()?.approved ?? false }
let deadline = timer(24h)
let race = quorum or deadline
let result = await race catch return
if race.selected() == deadline {
    return "escalate"
}
if result == none {
    return "impossible"
}
return "approved"
```

The predicate inspects only successful reviews. A second decline or failure makes two approvals impossible, so the quorum can win the race with `none`. Two matches give two approvals and the corresponding sources in durable completion order. A timer win selects the timer itself. See the [complete example and recovery rules](design-decisions.md#adr-411--compose-temporal-selections-with-earliest).

Selection preserves queued and active work. To stop listening after the first approval, explicitly cancel the remaining receive before the next suspension.

```relang statements
let waits = [firstApproval, secondApproval]
let first = await waits.earliest(1) catch return
waits.cancel()
```

When the first approval wakes this code, its delivery and withdrawal of the other receive commit together. Even a second approval already in the inbox remains available for a later receive. A crash before commit retries the first delivery. See [signal delivery](relang-signals-proposal.md#3-delivery-order-and-recovery).

A list that mixes success types, such as a request and a timer, depends on [ADR 10.3](design-decisions.md#adr-103--widen-the-result-type-of-a-handle-without-changing-identity). Both `or` and `earliest(1)` skip failures while a success is possible. If every candidate fails, `or` yields `OrFailed` and `earliest(1)` yields `none`.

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

If A wins, protect the shared flight and hotel A. Request cancellation of a pending B and correct it if it succeeds anyway. If both branches fail, a successful flight may still need reversing. Full compensation visits all registered effects once, even through failed branches. Neither race resolution nor `catch return` starts compensation.

For a failed join, suppose the car fails at 100 ms while flight and hotel are pending. Calling `group.compensate(f)` requests both cancellations at entry. If the hotel succeeds at 300 ms, start its correction immediately. If the flight fails at 500 ms, skip its handler. Once the hotel correction succeeds, return the original join failure. A failed correction instead yields [`CompensationFailed`](relang-failures-proposal.md#49-compensation-failures).

### 6.2 Limiting actions within one correction

```relang statements
let booking = reservePackage(trip).compensateWith {
    let flight = cancelFlight(it.flightId)
    let hotel = cancelHotel(it.hotelId)
    let car = cancelCar(it.carId)
    [flight, hotel, car].concurrency(2)
    flight and hotel and car
}
```

When the handler runs, up to two of its three actions can be active at once. The last expression returns the join handle. As usual, `and` fails on the first failure. The other actions can still be pending at that point.

A separate booking has its own group. A limit on the original bookings does not constrain the corrective actions. For a list of bookings, call `bookings.compensate()` to begin cancellation and compensation immediately. Waiting for `await bookings` first would delay both until all the bookings settle. Use [separate calls](relang-spec-v0.1-canonique.md#69-explicit-compensation) for strict sequencing.

## 7. Summary

A handle preserves operation identity within its execution. Use `await` to observe the outcome, `catch return` to propagate failure, `and` for fixed products, `or` for first success, `earliest` for temporal selection and `selected()` for successful sources.
