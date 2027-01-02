# Branches and loops

Use `if` and `else` to select a branch. Loops support `while`, `for`,
`break` and `continue`. A range excludes the upper bound with `..` and includes it with `..=`.

## Choosing a value

An `if` expression selects one block. The other block does not run.
Supply `else` when the result is needed. A statement can omit it.

<code-block lang="text" src="../examples/loops/branch.re"/>

Conditions require a `Bool`. To test a number, choose the condition
explicitly, for example `if count > 0 { ... }`. The braces are required.
Parentheses around the condition are optional.

<code-block lang="text" src="../examples/loops/invalid-condition.re"/>

## Repeating while a condition holds

A `while` loop tests its condition before each iteration. Use `continue`
to skip the remainder of an iteration and `break` to leave the loop.
Update the counter before a possible `continue` so the next test can change.

<code-block lang="text" src="../examples/loops/while.re"/>

## Waiting inside a loop

Each iteration has its own local bindings. The worker keeps the current
item, the accumulator and the position in the list while waiting. The
first reply changes the total to 7. The second adds 3 to that saved value.

<code-block lang="text" src="../examples/loops/saved-total.re"/>

## Iterating over ranges and lists

<code-block lang="text" src="../examples/loops/inclusive-range.re"/>

The endpoints of a range are integers. An exclusive range with equal
endpoints is empty. The inclusive form visits that value once. A range
whose start exceeds its end skips the body. The endpoints are evaluated
before iteration. The loop variable is immutable and scoped to the body.

<code-block lang="text" src="../examples/loops/empty-range.re"/>

Group an endpoint that uses `wait`, `await`, `catch` or `??` in parentheses.
For example, `1..=limit catch 3` produces `RL1001`. In `1..=(limit catch 3)`,
the [fallback](reference-operators.md) supplies the inclusive endpoint.
Here the example provider returns `ActionFailed` for `stock`. After the
worker resumes, the loop visits 1, 2 and 3.

<code-block lang="text" src="../examples/loops/fallback-bound.re"/>

A [list](reference-lists.md) loop evaluates its input once and visits each position in order.
Each iteration gets a fresh immutable binding. A typed empty list skips the body.
For example, declare `let xs: [Int] = [];` before using `for n in xs { n }`.
A populated row can supply the element type of an empty sibling.
For `[[], []]`, give the outer binding an explicit type such as `[[Int]]`.
The loop below visits both rows, including the empty one.

<code-block lang="text" src="../examples/loops/rows.re"/>

Use `continue` to skip the rest of the current iteration or `break` to
leave the innermost loop. Both produce `RL2017` outside a loop or
when used inside a [map body](reference-lists.md#mapping-each-item), a [reducer](reference-lists.md#reducing-a-list),
a [sort selector](reference-lists.md#sorting-a-copy) or a `filter`,
`find`, `any` or `all` predicate to reach an outer
loop. This example attempts to break out of the loop from inside `any`.

<code-block lang="text" src="../examples/loops/invalid-break.re"/>

Instead, test the result in the loop body with
`if [1].any { it == n } { break }`.

<code-block lang="text" src="../examples/loops/skip-and-stop.re"/>
