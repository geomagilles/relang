# Functions and arguments

A function gives a calculation a name. Call it with parentheses even when
it takes no arguments. Use an expression body for a single calculation.
In a block, use an early return when a special case settles the result.

<code-block lang="text" src="../examples/functions/charge.re"/>

## Parameters and results

Declare the type of each parameter. A function can use an expression body or a
block. An explicit result type applies to both an explicit `return` and the
result of a block that reaches its end. Omit the result type to infer it for a
nonrecursive function. Function names are unique.

A result annotation must include `Failure` when a function returns a failure
directly or propagates one with `catch return`. Write `!Int` or `Int | Failure`
for either an integer or a failure. The checker infers both alternatives
when both paths are possible. A caller can [choose a fallback](reference-failures.md)
to recover locally. The example worker reports a failure for the
`stock` request, so the caller uses zero.

<code-block lang="text" src="../examples/functions/fallible.re"/>

A recursive function needs a declared result type so the checker can
type the recursive call before it has finished checking the body.
The first branch here stops the recursion for zero and negative inputs.

<code-block lang="text" src="../examples/functions/recursion.re"/>

A result annotation checks every return path. To fix this function,
return the integer `0` or change the declared result type to `String`.

<code-block lang="text" src="../examples/functions/wrong-result.re"/>

## Which calls can suspend?

Call a function that waits just like any other function. Here `total`
returns an `Int`. To compute it, `shipping` waits for the worker to fire
a timer. The worker saves both calls and the value 37. After a restart,
`shipping` returns 5 and `total` finishes the addition.

<code-block lang="text" src="../examples/functions/shipping.re"/>

The compiler follows calls through helpers and imports. It infers that both
`shipping` and `total` may suspend, even though only `shipping` contains
`await`. Neither declaration needs a modifier. The [editor](reference-editors.md#reading-function-effects)
shows the result type and possible suspension together. A function that
[selects a handle](reference-awaitables.md#selecting-a-handle-or-reading-its-result)
with `wait` can also suspend.

Writing `await shipping()` asks for a second wait on the integer that
`shipping` returns. The checker reports `RL2008`. Use `shipping()` on
its own as above. Use [`await`](reference-awaitables.md#reading-an-awaitable-type)
when the returned value is a handle.

<code-block lang="text" src="../examples/functions/extra-await.re"/>

### A wait in a fallback

The compiler considers both a successful path and the [failure handler](reference-failures.md).
It also follows calls in both directions when functions call each other.
Here `estimate` adds a fee of one to another quote. A failed quote calls
`estimate` with one fewer attempt.

<code-block lang="text" src="../examples/functions/quote.re"/>

Both functions may suspend. A particular call can still finish immediately.
`quote(0)` returns 20 without contacting the provider. For `quote(2)`,
the example worker reports two stock failures. Each failure starts a
call to `estimate`. The innermost `quote(0)` returns 20, then the two
pending additions give 21 and 22.
The [saved calls](reference-suspension.md#which-parts-run-again) retain
the earlier result and each unfinished addition.

## Purity and snapshot reads

Creating work and waiting for it are separate effects. A helper that
starts a timer is impure even if it immediately returns the handle.
A helper that [cancels work](reference-cancellation.md) is also impure.
A helper that only inspects the recorded state of an existing handle
can be pure for the current snapshot.

<code-block lang="text" src="../examples/functions/status.re"/>

| Function | What the compiler can infer |
| --- | --- |
| `start` | Creates a timer. It is impure and does not suspend. |
| `ready` | Reads the snapshot only if `check` is true. It is pure for that snapshot and does not suspend. |
| `finish` | May suspend at `await`, even when another caller already waited for the same handle. |

Before the timer fires, `ready(true, alarm)` returns false. The first
`finish` waits for the worker. The second sees the saved result, so one
event suffices. Now `ready(false, alarm)` short-circuits without checking
the handle and `ready(true, alarm)` observes success.

Purity also follows helper calls. Wrapping `start` in another function
still creates work. Calling [`now()`](reference-time.md#computing-a-deadline)
reads the clock and also makes a helper impure. Pure recursion, such as
`sumTo` above, stays pure. A pure calculation can still [panic](reference-failures.md),
for example when dividing an integer by zero.

## Named arguments and defaults

Supply positional arguments first, then named arguments in any order. Each
parameter can receive one argument. Only a declared default allows omission,
including for parameters with optional types. An earlier parameter can have a
default even when a later one is required.

<code-block lang="text" src="../examples/functions/defaults.re"/>

The function evaluates supplied arguments once in the order written, then
evaluates omitted defaults in parameter order. A default can read earlier
parameters. This order also applies when an argument or default suspends.

### Matching positional names

The compiler groups positional arguments by declared parameter type after
expanding aliases. Named arguments and omitted defaults stay outside these
groups. In a group of two or more, every argument must be a bare identifier
matching its parameter name exactly, including case, to avoid `RL2023`.

<code-block lang="text" src="../examples/functions/positional-names.re"/>

Both parameter types expand to `Int`. The matching names avoid a warning.
Swapping the names still gives 2500 because multiplication hides the swap,
but the checker warns. Parenthesizing either argument also triggers the warning.

One warning covers the affected groups in a call. Suggested labels start
at the first affected argument and continue through the last positional
argument. Verify the mapping before applying labels. The following call
names the second integer, leaving only one positional integer.

<code-block lang="text" src="../examples/functions/named-argument.re"/>

## Argument order and common errors

Argument labels select parameters. The expressions still run left to right.
The first expression below supplies `right` and records `1`. The next
supplies `left` and records `2`. The body then reads them in parameter order.

<code-block lang="text" src="../examples/functions/evaluation-order.re"/>

An optional parameter still needs an argument unless you declare a default.
For example, `label()` below needs `label(none)` or a declaration with
`name: String? = none`.

<code-block lang="text" src="../examples/functions/missing-argument.re"/>

Use the parameter's exact spelling. An unknown label produces `RL2016`.
Supplying a parameter twice or putting an unlabeled argument after a
labeled one also fails. The same argument rules apply to
[record constructors](reference-records.md).

## When a default suspends

A supplied value skips the default completely. Here the first call finishes
without sending a request. The second call waits for the worker's echo reply.
The left component survives that wait.

<code-block lang="text" src="../examples/functions/suspended-default.re"/>

The declaration of `price` allows a wait. At the call site the compiler
can be more precise. Supplying `fee: 0` leaves only integer addition.
Omitting `fee` includes the request and its wait. Any expression you
supply as an argument can itself call a suspending function.

See [requests](reference-operations.md) and [failure propagation](reference-failures.md).
Use [spawn](reference-spawn.md) to start a separate execution for a named function.

## Exiting during evaluation

A `return` inside a block exits its enclosing function even when the block
is part of an expression. A default expression can take this exit before
the body starts. Passing the argument explicitly bypasses it.

<code-block lang="text" src="../examples/functions/default-return.re"/>

A [map body](reference-lists.md#mapping-each-item) shares the enclosing function’s return boundary.
Use a named helper when you want a separate return boundary for each item.

Use [list predicates](reference-lists.md#searching-a-list) for `filter`, `find`,
`any` and `all`. For two parameters, see [reduce](reference-lists.md#reducing-a-list).
A [sort selector](reference-lists.md#sorting-a-copy) takes one item.
Ordinary function calls do not accept a trailing block.
