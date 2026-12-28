# ReLang timers

A timer resolves to a UTC `Timestamp`. It supports delays and absolute deadlines. The following signatures describe built-in operations.

```text
timer(d: Duration)   -> *Timestamp
timer(at: Timestamp) -> *Timestamp
```

## 1. Choosing a timer

A `Duration` selects a relative delay. A `Timestamp` selects an absolute deadline. The compiler chooses by the static argument type. If the argument is a union of both, narrow it first. These two built-in forms do not introduce user-defined overloads.

```relang statements
let t = timer(5s)
let firedAt = await t catch return
```

```relang statements
let deadline = now() + 1h
await timer(deadline) catch return
```

## 2. Clock and persistence

`now()` reads the executing machine's current UTC wall clock. A stored clock value survives a checkpoint unchanged. A new read after recovery can return a different time.

When creating a timer, compute its absolute deadline once. For a delay, `fireAt = now() + d` uses [checked timestamp addition](relang-operators-proposal.md#26-timestamp-arithmetic). Overflow panics before allocating a handle or queuing a timer. An overdue deadline within range remains valid. For an absolute deadline, `fireAt = at`. At suspension, commit `fireAt` and the handle identity with the command batch and continuation. Only then can the timer fire. Timers consume no [action dispatch slots](relang-spec-v0.1-canonique.md#610-limiting-action-dispatch). A deadline can win while requests are still queued.

Resume a pending timer using the saved deadline. An overdue timer is eligible immediately. A five-second timer recovered after four seconds has roughly one second remaining, even if the worker has changed. Commit one terminal resolution per timer ID. A late or duplicate wake-up cannot replace a recorded timestamp or cancellation.

## 3. Race work against time

```relang statements
let pause = timer(30s)
let work = http.get(url)
let winner = await (work or pause)
match winner {
    r: HttpResponse -> use(r)
    ts: Timestamp -> onTimeout()
    f: Failure -> handleFailure(f)
}
```

The [coordination rules](relang-awaitables-proposal.md) select the first **success**.

| Event | Observed result |
|---|---|
| The request succeeds first | The response |
| The request fails and the timer later succeeds | The timer timestamp |
| The timer fails and the request later succeeds | The response |
| Both fail | `OrFailed` |
| A runtime deadline ends a directly awaited action with no outstanding uncertainty | `ActionTimedOut` |

Only the timestamp arm in this example identifies a timer win. The loser keeps running. Call `work.cancel()` in that arm to request its cancellation. A request can still affect a remote service after the timer wins. Use the [action recovery rules](relang-actions-proposal.md#9-durability-of-action-results) before retrying it.

### When a charge is in doubt

Suppose both handles in `await (charge() or timer(5s))` exist when the worker loses the charge acknowledgement. The replacement worker cannot establish the result or safely repeat the charge. The execution enters [`Suspended(OutcomeUnknown)`](relang-execution-model.md#22-resume-behavior).

The timer can still fire. The runtime commits its timestamp as the winner. The win does not resolve the uncertainty. Even after a restart the workflow cannot run the timeout handler until reconciliation clears every blocking uncertainty. A late receipt settles the charge and leaves the original timestamp as the race result. If the host cancels the execution first, the handler never runs.

## 4. Same-type races

The expression `task or timer(d)` combines two `Timestamp` successes into a single `Timestamp` type if `task` is also a `*Timestamp`. A value alone cannot identify its source. Keep the race handle to identify the first success with `(wait race catch return) == deadline`. For two handles of the same type, `earliest(1)` can also select the first success. Here the caller handles the absence of a success explicitly.

```relang statements
let reading = readEventTime()
let deadline = timer(30s)
let first = [reading, deadline].earliest(1)
let handles = wait first catch return
if handles == none {
    return handleBothFailures(reading.failure()!, deadline.failure()!)
}
if handles![0] == deadline {
    reading.cancel()
    return onTimeout()
}
let timestamp = await reading catch return
return handleReading(timestamp)
```

A failed reading leaves the timer in contention. A canceled timer leaves the reading in contention. Only two failed inputs produce `none`, which passes through `catch return`. A list decision supplies one timestamp and one original source. Use `or` when total failure should produce `OrFailed`.

## 5. Direct failures

```relang statements
match await timer(10s) {
    ts: Timestamp -> onFire(ts)
    f: Failure -> handleFailure(f)
}
```

When the runtime cancels a timer, its handle resolves to `ActionCanceled` with `actionType` equal to `"timer"`. A successfully fired timer never produces a timeout failure.

## 6. Summary

Use `timer` with `or`, or with `earliest(1)` for handles of the same success type, to compose timeouts in v0.1. The runtime persists an absolute deadline and reuses resolved outcomes. A dedicated `timeout` primitive is outside the core.
