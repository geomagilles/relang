# Operators and comparisons

Use `+`, `-`, `*`, `/` and `%` for arithmetic, and `==`, `!=`, `<`, `<=`, `>`
and `>=` for comparisons. Boolean expressions use `not`, `and` and `or`.
Use parentheses to construct a [product](reference-products.md), for example
`(price & count)`. A bare `price & count` is invalid as a value expression.

<code-block lang="text" src="../examples/operators/precedence.re"/>

## Precedence and evaluation

Read these binary operators from highest to lowest precedence. Parentheses
override the grouping. The [safe arithmetic](reference-numbers.md) forms
have the same precedence as their strict counterparts.

| Group | Operators |
| --- | --- |
| Multiplication, division and remainder | `*`, `/`, `%` |
| Addition and subtraction | `+`, `-` |
| Ordering | `<`, `<=`, `>`, `>=` |
| Equality | `==`, `!=` |
| Type test | `is`, `is not` |
| Conjunction | `and` |
| Disjunction | `or` |
| Optional fallback | `??` |

Arithmetic at the same level groups from the left. Fallback groups
from the right, so `a ?? b ?? c` means `a ?? (b ?? c)`. A product needs
parentheses around the complete construction. For example, `(a + b & c)`
pairs the sum with `c`.

[Compound assignments](reference-bindings.md#compound-assignment) such as
`+=` and `*=` are statements. They have no expression precedence. The
entire right operand is grouped before applying the update.

### Prefixes, casts and postfix operations

Use `not` for Boolean negation, unary `-` for numbers and durations, and
`-?` for optional negation. A cast follows unary negation and binds before
multiplication. Group a cast before indexing, field access or unwrapping.
`await` binds more tightly than field access, indexing and postfix `!`.
In `await r.alarm`, the wait applies to `r`. The record itself is not a
handle, so the checker reports `RL2008`.

<code-block lang="text" src="../examples/operators/await-field.re"/>

Use `await (r.alarm)` to select the field first, or `await (alarms[0])` to
select a list element. Both waits here refer to the same timer, so only
the first one suspends. Write `(await h)!` to emphasize that `!` applies
to the outcome.

<code-block lang="text" src="../examples/operators/grouped-wait.re"/>

`not` binds more tightly than comparison and type tests. Use `not (n > 2)`
to negate the comparison. Without parentheses the checker rejects `not n`
with `RL2006` because `n` is an integer. For a type test, use `n is not Int`
or `not (n is Int)`.

<code-block lang="text" src="../examples/operators/negate-comparison.re"/>

<code-block lang="text" src="../examples/operators/unary.re"/>

### Which operands run?

Boolean `and` skips the right side when the left is false. Boolean `or`
skips it when the left is true. Both sides still have to type-check.
With handles the same words [coordinate operations](reference-coordination.md).

<code-block lang="text" src="../examples/operators/short-circuit.re"/>

The skipped operand can contain a wait. Here the first call finishes
without starting a timer. Only the second call suspends. Compare this
with [safe arithmetic](reference-numbers.md#optional-arithmetic), which
evaluates both operands.

<code-block lang="text" src="../examples/operators/skipped-wait.re"/>

## Comparing values

Ordering requires two integers or two floats. For example, comparing
strings with `<` produces `RL2006`. To check whether text matches a label,
use `==`. To compare numeric text, parse it first and handle absence.

Use the same numeric type on both sides of each comparison. Choose a
conversion explicitly. Near the precision limit of a Float, that choice
can change the result. Ordering binds more tightly than equality.

<code-block lang="text" src="../examples/operators/rounding.re"/>

<code-block lang="text" src="../examples/operators/mixed-comparison.re"/>

Compare data of the same normalized type with `==` or `!=`. Aliases
expand to their underlying types. You can also compare an optional
with `none`. For a union, compare the active alternatives first.
An Int and a Float in the same union are different alternatives.
A record retains its nominal identity inside a union.
Two instances of the same variant compare by their fields. Equality on
failures includes metadata and nested causes. Compare individual fields
when you only need one property.

The current runtime has no element tag on an empty list. The checker
reports `RL2006` for equality on unions whose alternatives can share
the same stored representation, such as `[Int] | [String]`. Use distinct
named record variants to keep the alternatives identifiable. A dynamically
typed reply also needs a typed binding before comparison.

<code-block lang="text" src="../examples/operators/union-values.re"/>

## Structural equality

Equality checks record fields, product components and list elements
recursively. List order matters. Map insertion order does not. A key
whose value is `none` differs from a missing key. Data containing
operation handles does not support structural equality. A NaN compares
unequal even to itself inside a list.

<code-block lang="text" src="../examples/operators/map-equality.re"/>

JSON numbers compare by exact value. Array order matters. Object
names may appear in any order. For repeated names, the implementation
compares their values in occurrence order.

<code-block lang="text" src="../examples/operators/json-equality.re"/>
