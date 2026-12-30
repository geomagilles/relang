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

See [requests](reference-operations.md) and [failure propagation](reference-failures.md).

## Exiting during evaluation

A `return` inside a block exits its enclosing function even when the block
is part of an expression. A default expression can take this exit before
the body starts. Passing the argument explicitly bypasses it.

<code-block lang="text" src="../examples/functions/default-return.re"/>

Use [list predicates](reference-lists.md#searching-a-list) for `find`,
`any` and `all`. Ordinary function calls do not accept a trailing block.
