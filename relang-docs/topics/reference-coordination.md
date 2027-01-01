# Joining and racing operations

Use `and` when you need both results. Use `or` when either success is
enough. These operations produce a new handle.
Use `await` to read the group result. For a join, `wait` selects
the original handles. For a race, `wait` selects the winning handle.
The expression `await a or b` waits for the
whole race, just like `await (a or b)`. Group each wait separately to
combine Boolean results, as in `(await a catch false) or (await b catch false)`. The worker supports both forms.

Each group has its own [identity](reference-awaitables.md#comparing-handle-identity),
`id` and `createdAt`. Even repeating the same expression with the same
operands creates a different group.

## Waiting for both

On success the result is a [product](reference-products.md) in operand order, even
if the replies arrive in reverse order. A failure can settle the join
early with `AndFailed`. The worker starts both requests here and returns
their values after two replies.

<code-block lang="text" src="../examples/coordination/join.re"/>

Destructuring this outcome directly as a pair produces `RL2001` because
the result type includes `Failure`. Handle the
[failure](reference-failures.md) before splitting the product.

### Selecting the original handles

For handles with successful results `A` and `B`, the checker infers
`Awaitable<A & B, *A & *B>` for their join. The two prefixes answer
different questions. Both wait for the same decision.

| Expression | On success | On failure |
| --- | --- | --- |
| `wait (a and b)` | The original handles as `*A & *B` | `AndFailed` |
| `await (a and b)` | Their values as `A & B` | `AndFailed` |

Keep the inferred type if you want to select the handles. An explicit
`*(Timestamp & Timestamp)` hides the source and makes `wait` invalid.

<code-block lang="text" src="../examples/coordination/hidden.re"/>

Here `pair` keeps the source. Its alias `hidden` still lets you read
the result. The worker fires one timer per restart. Once the second
fires, both reads finish without waiting for another event.

<code-block lang="text" src="../examples/coordination/selected.re"/>

Each selected handle exposes its result type. Use `await` to read it.
Two positions can refer to the same timer. The worker needs only one
firing to fill both positions.

<code-block lang="text" src="../examples/coordination/repeated.re"/>

### Chains and nested joins

A continuous `a and b and c` chain creates one group with three direct
children. Its successful result is left-associated, `((x & y) & z)`.
Parentheses or a named intermediate create a separate group with its own
identity. For `a and (b and c)` the result is `(x & (y & z))`. If the
inner group fails, the outer cause can itself be an `AndFailed`.

For the chain, `wait` selects `((a & b) & c)`. In the nested case it
selects `a` and the inner join itself. Giving the inner join a result-only
type keeps its identity intact. The outer join still knows its two
direct operands.

<code-block lang="text" src="../examples/coordination/direct.re"/>

### Reading joined values safely

Use `catch return` inside a function that can return a failure.
Only the successful path reaches the binding. The worker's echo provider
returns both inputs, in this case 7 and 3.

<code-block lang="text" src="../examples/coordination/joined-total.re"/>

## Racing for the first success

Use `wait race` to find out which operation succeeded first. Here
the worker fires the fast timer first, even though it appears second
in the race. The selected handle is the original `fast`. Reading the
result with `await` gives the same timestamp as reading `fast` directly.

<code-block lang="text" src="../examples/coordination/timer-race.re"/>

For `a: *A` and `b: *B`, the checker infers `Awaitable<A | B, *A | *B>`
for `a or b`. This holds even when the operands hide their own sources.
On success `wait` returns a handle of type `*A | *B` and `await` returns
a value of type `A | B`. Both can return a failure. In this example
both timers return timestamps, so `winner` has type `*Timestamp`.
The annotation on `hidden` lets you read the result but hides the
source. Using `wait hidden` produces `RL2008`. Keep the original
race and its operands when you need to inspect individual branches.

### Identifying the winner after restart

Two requests can return the same value. Comparing the values cannot
tell you which branch won. The first recorded success wins, even when
the clock shows the same time for two successive replies. When several
successes share one resolution order, the leftmost of them wins.

<code-block lang="text" src="../examples/coordination/live-loser.re"/>

Here the worker answers `a` first. The losing request `b` stays eligible.
After the next restart its reply is also 7. A second `wait race` still
selects `a`. Creating a new race would create another operation.

A single timer can settle both operands of a race in the same transition.

<code-block lang="text" src="../examples/coordination/shared-order.re"/>

Here the timer also completes the pair. Both races see the same two
successes with the same resolution order. The first selects the pair,
and the second selects the timer.

### Inspecting a nested winner

In `a or (b and (c or d))`, the outer race can select `a` or the join.
Keep each inner group in a binding to inspect its own decision.

<code-block lang="text" src="../examples/coordination/nested-race.re"/>

The worker fires `c` and then `b` across two restarts. The outer winner
is `pair`. Reading `wait inner` identifies `c`. Reading `await race`
would give the product of the timestamps from `b` and `c`.

### When a child fails

Here the stock provider fails first. The race stays open. The second
reply settles it successfully. Replacing the echo with another failed
stock request would leave no successful child.

<code-block lang="text" src="../examples/coordination/fallback.re"/>

### Inspecting a failed group

When every child fails, both `wait race` and `await race` report the same
aggregate failure. Its `meta.sourceId` identifies the race.
In a failed race, `OrFailed.causes` holds one failure per operand in
source order, including repeated operands. Here the worker answers `a`
first, but the left operand is `b`. Its failure is first in the list.
The race settles only after both requests fail.

<code-block lang="text" src="../examples/coordination/all-failed.re"/>

A chain `a or b or c` has three direct causes on total failure.
In `(a or b) or c` the first of two causes is the inner `OrFailed`.
Binding the inner race separately keeps the same grouping. Even when
one request occupies every position, its failure keeps one identity.

<code-block lang="text" src="../examples/coordination/repeated-race.re"/>

A failed join has one decisive `AndFailed.cause`. The first direct
operand to fail supplies it. Later replies or cancellations preserve
that cause. Here the stock request fails first. The program keeps
running and receives the price after another restart.

<code-block lang="text" src="../examples/coordination/join-continued.re"/>

If the price is no longer useful, [cancel it explicitly](reference-cancellation.md).
Here the worker can still withdraw the unsent price request. Only the
stock reply is needed.

<code-block lang="text" src="../examples/coordination/join-cause.re"/>

## Grouping and cancellation

The runtime evaluates both handle operands from left to right, even
when the first handle has already failed. Boolean operands
[short-circuit](reference-operators.md). `and` binds more tightly than `or`,
so `a or b and c` races `a` against the pair from `b and c`. A join
combines the two successful types into a product. A race allows either
successful type. The wait can also return a failure.

A join failure leaves other operands eligible. Returning the failure
from the execution can [close the owner](reference-cancellation.md#when-the-execution-ends)
and prevent further sends. To keep shared work alive, handle the failure
and cancel only the unwanted branches. Calling `cancel()` on the entire
join also reaches shared operations.

A race leaves losing operations running. To stop a private timer,
[cancel the timer or the entire race](reference-cancellation.md#reaching-a-losing-branch).
Canceling the race also reaches pending work shared with other groups.

Here the timer `a` wins the race while the program waits on `pair`.
The request `b` remains eligible and the join still needs it.
The next reply and timer firing complete the join. Explicitly canceling
`race` after the first firing would also reach `b`.

<code-block lang="text" src="../examples/coordination/shared.re"/>

### Canceling before a signal arrives

A race can settle while the program waits elsewhere. In this example
the worker fires `alarm`, delivers `Approval(42)`, then fires the timer
that the program is waiting on. The losing receive takes the signal
before the program can call `cancel()`. Its reply stays available.

<code-block lang="text" src="../examples/coordination/late-signal.re"/>

If the next signal must go to another receive, wait on the race itself
and [withdraw the private receive](reference-cancellation.md#keeping-the-next-signal)
as soon as the timer wins, before waiting for another event.

When a race has already won but an [uncertain send](reference-step.md#reconciling-lost-replies)
prevents the caller from running, the JVM worker and a [step host](reference-step.md#delivering-a-signal)
can still accept signals. They defer matching until the caller runs or the owner closes. This gives
the resumed caller a chance to cancel a losing receive before it takes
a buffered signal.

## Timeouts

Race a request against a timer with `await (work or deadline)`.
Keep the individual handles to inspect their outcomes. A losing timer
can stay live until it fires or the execution closes. A timeout does
not prove that a provider stopped. Check the [recovery rules](explanation-runtime-versioning.md)
before repeating an external effect.

In this example the worker fires the timer before it delivers a provider
reply. The program identifies the winner by handle and explicitly
requests cancellation of the other operation before returning.

<code-block lang="text" src="../examples/coordination/timeout.re"/>

For Boolean operands see [short-circuit evaluation](reference-operators.md).
