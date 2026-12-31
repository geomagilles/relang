# Joining and racing operations

Use `and` when you need both results. Use `or` when either success is
enough. These operations produce a new handle.
Use `await` to read the group result. A group does not expose a
[direct source](reference-awaitables.md#selecting-a-handle-or-reading-its-result) for `wait`.
The expression `await a or b` waits for the
whole race, just like `await (a or b)`. Group each wait separately to
combine Boolean results, as in `(await a catch false) or (await b catch false)`. The worker supports both forms.

Each group has its own [identity](reference-awaitables.md#comparing-handle-identity),
`id` and `createdAt`. Even repeating the same expression with the same
operands creates a different group.

## Waiting for both

On success the result is a [product](reference-products.md) in operand order, even
if the replies arrive in reverse order. A failure can settle the join
early with `AndFailed`. Work already sent may still have effects.

<code-block lang="text" src="../examples/coordination/join.re"/>

Destructuring this outcome directly as a pair produces `RL2001` because
the result type includes `Failure`. Handle the
[failure](reference-failures.md) before splitting the product.

A continuous `a and b and c` chain creates one group with three direct
children. Its successful result is left-associated, `((x & y) & z)`.
Parentheses or a named intermediate create a separate group with its own
identity. For `a and (b and c)` the result is `(x & (y & z))`. If the
inner group fails, the outer cause can itself be an `AndFailed`.

### Reading joined values safely

Use `catch return` inside a function that can return a failure.
Only the successful path reaches the binding. The worker's echo provider
returns both inputs, in this case 7 and 3.

<code-block lang="text" src="../examples/coordination/joined-total.re"/>

## Racing for the first success

A failed child leaves the other eligible. If all children fail, the
result is `OrFailed`. A worker uses recorded resolution order and breaks
ties by operand order. Restarting preserves the winner.

<code-block lang="text" src="../examples/coordination/timer-race.re"/>

`awaitables()` gives you the child handles when the checker knows the
group structure. A general result type such as `*Timestamp` alone cannot
tell the checker which children exist.

### When a child fails

Here the stock provider fails first. The race stays open. The second
reply settles it successfully. Replacing the echo with another failed
stock request would leave no successful child.

<code-block lang="text" src="../examples/coordination/fallback.re"/>

### Inspecting a failed group

When every child fails, the group reports the aggregate failure.
In a failed race, `OrFailed.causes` holds one failure per operand in
source order, including repeated operands. Here the worker answers `a`
first, but the left operand is `b`. Its failure is first in the list.
The race settles only after both requests fail.

<code-block lang="text" src="../examples/coordination/all-failed.re"/>

A failed join has one decisive `AndFailed.cause`. Here the stock request
fails first. Later replies or cancellations cannot replace that cause.

<code-block lang="text" src="../examples/coordination/join-cause.re"/>

## Grouping and cancellation

Both handle operands are evaluated. `and` binds more tightly than `or`,
so `a or b and c` races `a` against the pair from `b and c`. A join
combines the two successful types into a product. A race allows either
successful type. The wait can also return a failure.

When a race succeeds or a join fails, the worker requests cancellation
of outstanding siblings. A child still needed by an independent pending
group can remain active. A canceled receive records `ActionCanceled`.
A request can already have reached its provider. A losing timer remains
eligible to fire while its owner is active.
To stop it, [cancel the timer or the entire race](reference-cancellation.md#reaching-a-losing-branch).
Canceling the race also reaches pending work shared with other groups.

## Timeouts

Race a request against a timer with `await (work or deadline)`.
Keep the individual handles to inspect their outcomes. A losing timer
can stay live until it fires or the execution closes. A timeout does
not prove that a provider stopped. Check the [recovery rules](explanation-runtime-versioning.md)
before repeating an external effect.

In this example the worker fires the timer before it delivers a provider
reply. The result describes what the caller observed at that point.

<code-block lang="text" src="../examples/coordination/timeout.re"/>

For Boolean operands see [short-circuit evaluation](reference-operators.md).
