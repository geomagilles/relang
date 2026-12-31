# Timers, requests and signals

A worker supplies the clock, delivers signals and connects requests to
providers. Starting an operation gives you a [handle](reference-awaitables.md).
For a primitive with successful result `T`, the handle has type
[`Awaitable<T, *T>`](reference-awaitables.md#keeping-the-source-type).
You can [select that handle](reference-awaitables.md#selecting-a-handle-or-reading-its-result)
with `wait` or read the result directly with `await`.
With the [file launcher](reference-cli.md#managed-events), supply one explicit
`TimerFired` event for each firing, even for an overdue timer.
A named provider or an incoming signal needs a host that supplies it.

## Timers

`timer(5s)` measures a delay from creation. `timer(deadline)` with a
[Timestamp](reference-time.md) uses that instant directly. The timer
resolves to a timestamp when the host delivers the firing.

| Signature | Deadline |
| --- | --- |
| `timer(d: Duration): Awaitable<Timestamp, *Timestamp>` | Creation time plus the delay |
| `timer(at: Timestamp): Awaitable<Timestamp, *Timestamp>` | The supplied instant |

An already due timer still needs a firing event. With the example
worker the following program suspends once. Testing the handle before
the wait observes its initial state.

<code-block lang="text" src="../examples/operations/due-timer.re"/>

## Choosing a timer argument

The checker selects `timer(Duration)` or `timer(Timestamp)` before execution.
An untyped reply can produce `RL2024` even with the argument label `d:`.
Bind a delay to a `Duration` or an absolute deadline to a `Timestamp` first.
If two branches produce different timer argument types, call `timer` inside
each branch so each call has one argument type.

<code-block lang="text" src="../examples/operations/delay-reply.re"/>

## Requests

In `request("quote", 21, 1, 5s)`, the arguments give the provider name,
input, attempt count and timeout. The host implements the provider. Use
a binding annotation to check a reply before using it. Here the echo
provider returns its input.

<code-block lang="text" src="../examples/operations/price.re"/>

### Setting a request policy

All four parameters are required. The table gives their labels for
[named calls](reference-functions.md#named-arguments-and-defaults).

| Parameter | Input | Rule |
| --- | --- | --- |
| `name` | `String` | A nonblank provider name |
| `argument` | Transferable data | The provider receives this value |
| `attempts` | `Int` | From 1 through 2,147,483,647 |
| `timeout` | `Duration` | Strictly positive |

Invalid policy values cause an `INVALID_REQUEST` panic. A deadline that
overflows the timestamp range causes `TIME_OVERFLOW`. The attempt count
limits attempts by the host. A missing reply alone does not authorize
a second effect. See [reconciling an uncertain request](explanation-runtime-versioning.md#upgrading-a-durable-worker).

<code-block lang="text" src="../examples/operations/request-policy.re"/>

## Signals

Declare the payload with `signal Approval { id: Int }`. In a JVM
`DurableWorker`, `receive<Approval>()` creates a wait for a matching
record. The worker matches signals in arrival order. [Reconciliation can delay matching](reference-recovery.md#signals-during-reconciliation). A receive does
not send a request. The [native managed API](reference-native-builds.md#managed-runner)
rejects scripts with a receive when opening a session.
[Cancel a receive](reference-cancellation.md#keeping-the-next-signal) to leave the next signal for another wait.

The worker in this example delivers `Approval(42)` after the program
suspends. The function propagates a [failure](reference-failures.md)
with `catch return` before accessing the field.

<code-block lang="text" src="../examples/operations/approval.re"/>

The expression `receive<Approval>()` has type `Awaitable<Approval, *Approval>`. The type
between angle brackets must name a signal. A regular record with the
same fields cannot be used there. Change `type` to `signal` when
the record represents an incoming message.

<code-block lang="text" src="../examples/operations/invalid-signal.re"/>

## Sending data across a boundary

The same transfer rules apply to request arguments, signal fields,
[step commands](reference-step.md) and external module entry signatures.
For example, a signal containing a list of timers cannot be delivered
from another execution. Send a list of timestamps instead.

<code-block lang="text" src="../examples/operations/signal-payload.re"/>

A handle belongs to its execution. Send the data obtained with
`await`. The checker examines the whole payload type, including the
element type of an empty list and every alternative of a union.

<code-block lang="text" src="../examples/operations/request-payload.re"/>

Use [step commands](reference-step.md) when your host supplies individual
replies to compiled code.

## Checking a record in a reply

A dynamic reply can carry different data on different calls. A record tag
still identifies a declaration. The receiver checks the declared fields,
including the elements of nested lists.

<code-block lang="text" src="../examples/operations/transfer.re"/>

The echo provider returns the same `Batch`. Its second price is 3.5.
A provider that returns a `Batch` containing an integer in the first position
violates the declared `[Float]` contract even though the program reads only
the second element. The host must preserve the committed state when rejecting
invalid input. It cannot repair the tag by silently converting the integer.
See [checking a host value](reference-types.md#checking-values-from-a-host).

A managed worker can retain a handle in a local result because it owns the
operation table. An external caller cannot use that reference in a different
execution. A [step result](reference-step.md#deciding-what-to-return) must
be transferable even when the host never reads it. Return data obtained
from the handle or return `unit`.
