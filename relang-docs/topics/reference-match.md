# Pattern matching

A `match` evaluates its subject once and takes the first matching arm.
Use literals, `none`, type tests or bindings. A final `_` accepts anything
left over. A bare name binds any value, even if the name also denotes a type.
Use `is Approved` to test a variant. A bare `Approved` hides every following
arm and triggers warning `RL2029`. The same warning applies when a product
of bindings and wildcards accepts every possible subject. An empty arm body `{}` yields `unit`.

## Covering every case

The compiler reports `RL2028` if an alternative is missing. Cover every
alternative, including any added later. A [union](reference-products.md#union-types) arm covers all its
remaining alternatives. Count absence separately for an optional value and
include `Failure` when matching a fallible value such as `!Decision`.

<code-block lang="text" src="../examples/match/wildcard.re"/>

For a closed set of variants, name every case if you want a new variant
to force a review of this expression. The following match lacks a case
for `none`. Add `none -> 0` to give it a result.

<code-block lang="text" src="../examples/match/missing-case.re"/>

## Type tests and bindings

Group a type test before another test or comparison, as in `(value is Int) == true`.
The compiler rejects tests that would need to distinguish `[Int]` from `[String]`
in a union by inspecting an empty list. The same restriction applies to pending
handles such as `*Int | *String`. Testing a narrower payload, for example
`xs is [Int]` for `xs: [Int | String]`, also fails with `RL2015`. Use distinct named records to tell the cases apart.

Use `is` and `is not` to test a value. In a match on a named subject,
`is Declined` makes its fields available inside that arm.

<code-block lang="text" src="../examples/match/narrowing.re"/>

For a computed subject, bind the whole record as `d: Declined`. Extract
fields with a separate `let` in the arm body. Field destructuring directly
in a pattern is invalid. The following program waits to get the decision,
then waits again with the selected record and its field still in scope.

<code-block lang="text" src="../examples/match/saved-binding.re"/>

## Product patterns

Product patterns preserve order and grouping. A binding is local to its arm.

<code-block lang="text" src="../examples/match/pair.re"/>

## Matching without a subject

For computed conditions, omit the subject and finish with `_`. Conditions
run in order until one is true. To compare several expressions with a single
expensive result, save that result in a local first.

<code-block lang="text" src="../examples/match/conditions.re"/>

## Leaving an arm

An arm can be an expression, a block, or a direct control transfer.
A `return` exits the surrounding function. Inside a loop, `continue`
skips to the next iteration and `break` ends the loop. These paths
do not contribute a value to the result type of the other arms.

<code-block lang="text" src="../examples/match/loop-exits.re"/>

Only 1 and 3 contribute to the sum. The loop never reaches 5. See
[branches and loops](reference-loops.md) for the corresponding `if` form.
