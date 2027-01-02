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

Both the worker and the [step host](reference-step.md#delivering-a-timer)
commit the absolute deadline once. Recovery keeps that instant, even
when a relative delay has already elapsed. The scheduler supplies each
firing separately. Two timers with the same deadline can arrive in
either order. A [race](reference-coordination.md) uses the first
successful delivery, even when both firing timestamps are equal.

For a relative timer, adding the delay to the creation time must fit
in a signed 64-bit millisecond timestamp. At 1 ms past the epoch,
`timer(9223372036854775806ms)` reaches the maximum instant. Adding one
more millisecond causes a terminal `TIME_OVERFLOW` panic before the
runtime allocates a handle or registers a timer. A representable deadline
in the past is valid. See [the clock example](reference-time.md#reading-the-clock-after-a-restart)
for a timer scheduled against an earlier reading.

## Choosing a timer argument

The checker selects `timer(Duration)` or `timer(Timestamp)` before execution.
An untyped reply can produce `RL2024` even with the argument label `d:`.
Bind a delay to a `Duration` or an absolute deadline to a `Timestamp` first.
If two branches produce different timer argument types, call `timer` inside
each branch so each call has one argument type.

<code-block lang="text" src="../examples/operations/delay-reply.re"/>

## Typed payment actions

A charge can succeed with a receipt or a decline. The checkout below
accepts both as business outcomes. Only a failure reaches the third arm.

Start with these two files in one source root. The entry is
`checkout.process` in `checkout.relang`. Pass the order in the first
comment. The [step host](reference-step.md#payment-commands) supplies
the two events at the end of the file.

<code-block lang="text" src="../examples/bindings/checkout.relang"/>

At 100 ms the host receives one charge command. Calling `charge` creates
work and returns a handle of type `*ChargeResult`. The `await` in
`process` suspends while that handle is pending. At 200 ms the host
delivers a `payments.Declined` record. The `d` arm returns that record,
including its reason. A [failure fallback](reference-failures.md) would
leave this value unchanged.

The second file, `payments.relang`, defines the adapter. The example uses
a deterministic host. It does not contact a payment processor.

<code-block lang="text" src="../examples/bindings/payments.relang"/>

The compiler checks the imported signatures and record fields before
execution. Call `payments.charge(order)`, `payments.chargeWithin(order, deadline)`
or `payments.transfer(sender, amount, recipient)` from your module.
Each returns a handle whose successful value is `Receipt | Declined`.

In the `payments` module, call `boundAction` with the literal
`"payments.charge"` followed by an `Order` and an optional `Duration`,
or the literal `"payments.transfer"` followed by a `Transfer` record.
The names `payments.charge` and `payments.transfer` are reserved.
Passing either name to `request` or `dispatch` fails before a send.

### Choosing transfer arguments

Arguments evaluate in source order. The wrapper captures one transfer
with its sender, integer amount and recipient. Passing a `Float` amount
is a type error, even for `2.0`. Use an integer such as `2`.

In `payments.transfer(a, 2, b)`, both accounts have type `AccountId`.
The checker issues one [positional warning](reference-functions.md#matching-positional-names)
even though the amount separates the two accounts. Naming the last
argument `recipient: b` removes the ambiguity. The bare names `sender`
and `recipient` in their matching positions also avoid the warning.
Neither spelling changes the order of the arguments.

### Deadlines and outcomes

A charge has a 60-second default timeout. A valid duration passed to
`chargeWithin` can shorten the deployment timeout. The earlier deadline
applies. Consider the following cases for an order already validated by
the compiler.

| Event or condition | What the caller observes |
| --- | --- |
| The host approves the charge | `Receipt` with a string `id` |
| The host reports a business refusal | `Declined` with a string `reason` |
| The provider reports a definitive outage | `ActionFailed` with `ProviderUnavailable` |
| The caller supplies zero, a negative duration or a deadline beyond the timestamp range | Local `ActionFailed` with `InvalidRequest`. No provider attempt takes place. |
| The deployment sets an invalid deadline | `InvalidPolicy` blocks execution before a handle or command is committed. The host must repair the policy. |

The host commits evaluated arguments, binding identity and effective
policy together. A [restart](reference-recovery.md#recovering-a-payment)
keeps the original deadline and attempt budget. A lost reply leaves the
outcome uncertain. The host needs evidence before it can repeat the work.

## HTTP GET

Use the linked `http.get(url: String): *HttpResponse` to check two pages.
Put `pages.relang` and `http.relang` in the same source root. Run
`pages.check` with the base URL in the first comment. The
[local host](reference-runner.md#local-http-replies) supplies the replies
without making network requests.

<code-block lang="text" src="../examples/bindings/pages.relang"/>

The other file defines the response fields and binds the operation.

<code-block lang="text" src="../examples/bindings/http.relang"/>

The first call evaluates the URL and creates a handle. The `await`
suspends until the host delivers the reply for command 0 at 200 ms.
The first page returns 200, so `describe` reads `statusText` and returns
`"OK"`. Only then does the second call start. At 300 ms command 1
returns a final 404. The `ActionFailed` arm matches `HttpStatus` and reads
its integer status. The result is `"OK, HTTP 404"`.

A 2xx reply carries a byte body and a JSON object of headers. Each header
value is a string or an array of strings. Checking for 404 in the
`HttpResponse` arm would miss the error. This GET binding treats a final
non-2xx status as a [family error](reference-failures.md#failure-variants).
The [payment adapter](reference-operations.md#typed-payment-actions)
chooses to return a known decline as data.

Pass an absolute HTTP or HTTPS URL with a host. An integer argument
fails type checking. An invalid URL string resolves the handle locally
with `InvalidRequest`, without a provider command. Calling `request` or
`dispatch` with the reserved name `http.get` also fails. Import the linked
module so the compiler can check the signature.

The [step host](reference-step.md#http-commands) allows one attempt
and 60 seconds by default. A confirmed timeout produces `ActionTimedOut`.
A lost reply keeps the outcome uncertain. After a restart the host can
deliver the recorded answer with the original operation ID. The program
continues from the saved wait without issuing another GET.

## Limiting a batch of actions

Use `[Awaitable<T, S>].concurrency(n: Int) -> [Awaitable<T, S>]`
or `[*T].concurrency(n: Int) -> [*T]` to bound the number of active
external actions. Apply it after [mapping](reference-lists.md#mapping-each-item)
and before the first suspension. The call returns the same list, including
duplicate positions and the original source types. Discarding the result
keeps the limit. The call itself never suspends.

Run `batch.fetchBatch` with the four URLs in the first comment. Put
`batch.relang` beside the [HTTP binding](#http-get) above.

<code-block lang="text" src="../examples/bindings/batch.relang"/>

The map creates all four handles. At the first wait the host receives
three commands. The second request fails at 200 ms, freeing a slot for
the fourth while the first is still pending. The caller collects replies
in input order and replaces each failure with zero. Two requests to the
same URL count separately. Repeating a handle counts once.

Does time in the queue count toward the timeout? Yes. Each request's
timeout starts when you create it. For example, create two requests
together with a timeout of 5 ms each and a limit of one. If the first
is still running when both deadlines pass, the second fails with
`ActionTimedOut` without a provider attempt. Allow enough time for
both the expected queue wait and the call.

A positive integer larger than the batch is valid. An empty list produces
no requests and collecting it returns an empty list.

<code-block lang="text" src="../examples/lists/limit-empty.re"/>

A fractional limit produces `RL2001`. Use a positive `Int` as above.
Zero or a negative integer causes an `INVALID_CONCURRENCY` panic, even
on an empty or already committed list. Optional access with `?.` skips
the argument when the list is absent.

<code-block lang="text" src="../examples/lists/limit-invalid.re"/>

Only pending external actions created since the last commit can join.
A wait that completes immediately leaves them eligible. A helper that
suspends during the map can commit earlier actions before the limit applies.
Warning `RL2033` points to that possible suspension. Move the wait after
the limit. Warning `RL2032` marks a call that is already too late.

Timers, signal receives and spawned children take no slots. A retry or
uncertain attempt keeps its slot. A definitive outcome releases it.
A caller that can now run gets to withdraw queued work before refill,
even if it must wait for reconciliation first. Successful closure preserves
the queue. Failed closure stops new admissions. See the
[step trace](reference-step.md#dispatch-admission) for the command order.

In this build, assigning two limits to the same uncommitted action causes
an `OVERLAPPING_LIMITS` panic before publication. Use disjoint batches.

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

Use a signal when another system can send a message before or after
the program starts waiting. Declare its record with `signal`. Calling
`receive<Approval>()` creates a handle for one incoming approval.
The call returns immediately. Reading it with `await` can suspend.

The worker in this example delivers `Approval(42)` after the program
suspends. The function propagates a [failure](reference-failures.md)
with `catch return` before accessing the field.

<code-block lang="text" src="../examples/operations/approval.re"/>

The expression `receive<Approval>()` has type `Awaitable<Approval, *Approval>`. The type
between angle brackets must name a signal. A regular record with the
same fields cannot be used there. Change `type` to `signal` when
the record represents an incoming message.

<code-block lang="text" src="../examples/operations/invalid-signal.re"/>

### Waiting up to a day for approval

Start `approval.decide` with no arguments. The trace shows an early
approval. The host saves the start, accepts message A and runs the
entry. The first wait still suspends. Only a separate match delivers A.

<code-block lang="text" src="../examples/signals/approval.relang"/>

The two [constructor calls](reference-records.md) `Approval(true, "Sam")`
and `Approval(reviewer: "Sam", approved: true)` create the same value.
Neither sends a message. The host provides that value and a stable
message ID. In a linked program the declaring module identifies the
channel. An import alias does not create another queue.

The receive is created first, then the timer. The 24 hours start when
the timer is created, at 102 ms in the trace. The first successful
delivery wins the [race](reference-coordination.md).

| What happens first | Result |
| --- | --- |
| The host matches an approval with `approved` equal to `true` | `approved` |
| The host matches an approval with `approved` equal to `false` | `declined` |
| The host delivers the timer firing at or after 86400102 ms | `escalated` |

A decline is a successful delivery. A buffered message alone cannot
win, and passing the deadline alone cannot fire the timer. Finishing
the execution releases the other wait. If the program continues, a
losing receive can still consume a message. [Cancel it](reference-cancellation.md#keeping-the-next-signal)
before the next suspension if the message belongs to another wait.

If one branch fails, the other can still succeed. When both fail the
race yields `OrFailed`. The next example forces that outcome by
withdrawing both waits after a short timer fires.

<code-block lang="text" src="../examples/signals/withdraw-both.re"/>

Use the [file launcher](reference-cli.md#managed-events), the JVM worker
or a [step host](reference-step.md#delivering-a-signal). The
[native managed API](reference-native-builds.md#managed-runner)
rejects scripts with a receive when opening a session.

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
