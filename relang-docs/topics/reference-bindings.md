# Variables and scope

Declare a name with `let` to keep its value fixed or with `var` to allow
reassignment. The keyword `var` cannot be used as an identifier.
Both declarations require an initializer. An assignment
must match the declared or inferred type. For example, a `Float` variable
accepts `2.0` or `2 as Float`. Assigning `2` produces `RL2001`.

<code-block lang="text" src="../examples/bindings/reassign-float.re"/>

## Updating a binding

An assignment replaces the whole value. For [lists](reference-lists.md)
and [maps](reference-maps.md), assign the result of `append` or `put`.
An earlier binding still refers to the previous collection.

<code-block lang="text" src="../examples/bindings/append-copy.re"/>

The initializer sets the inferred type. If you want to clear a number
later, declare `var price: Int? = 7`. A variable initialized with `7`
alone accepts only integers. An annotation checks the initializer too.

## Compound assignment

To update a running total, write the operator and `=` together. The five
forms `+=`, `-=`, `*=`, `/=` and `%=` combine the old value of a `var`
with the entire expression on the right, then store the result in that variable.

<code-block lang="text" src="../examples/bindings/compound-arithmetic.re"/>

The first update adds `2 * 3` to `10`, giving `16`. The remaining updates
produce `15`, `30`, `10` and finally `2`. Each update counts as a write
for the unused-variable warning `RL2027`.

Use a single name as the target. A field, an indexed element or even a
parenthesized name is invalid. The nearest binding must be mutable. A
`let`, constant or loop variable produces `RL2026`, and a parameter produces
`RL2012`. The diagnostic points to the name. Use a local `var` for the
running value.

Keep the two characters of the operator together. A space inside `+ =`
splits it into two tokens. An update is a statement. You cannot chain
updates, pass one as an argument or [return it](reference-source.md#block-results-and-return).
Read the updated variable in a separate expression.

### Choosing compatible operands

The checker first applies the [strict operator](reference-numbers.md) to
the two operands, then checks whether the variable can hold the result.
There is no implicit conversion. Here `+=` reports `RL2006` because
`Int` and `Float` cannot be added directly.

<code-block lang="text" src="../examples/bindings/compound-mixed.re"/>

To accumulate fractions, start with a floating-point value.

<code-block lang="text" src="../examples/bindings/compound-fraction.re"/>

| Variable | Valid updates |
| --- | --- |
| `Int` | All five operators with an `Int`. Integers stay exact within host resource limits. |
| `Float` | Addition, subtraction, multiplication and division with a `Float`. Remainder is unavailable. |
| `String` | Append another string with `+=`. |
| `Duration` | Add or subtract a duration, or multiply or divide by an integer. |
| `Timestamp` | Add or subtract a duration. |

Subtracting two [timestamps](reference-time.md) produces a duration.
Using `-=` with two timestamps therefore reports `RL2001` at the operator.
Bind the elapsed duration to a separate name instead.

Integer division truncates toward zero. For `-7` divided by `3`, the quotient
is `-2` and the remainder is `-1`. Duration division also discards fractional
milliseconds. Here the first update gives `21ms`. Dividing by two
leaves `10ms`.

<code-block lang="text" src="../examples/bindings/compound-scale.re"/>

An integer zero divisor causes a panic at the full `/=` or `%=` token.
A failure inside the right operand retains its own source location.

### Evaluation across a wait

ReLang reads the original value once, before evaluating the right operand.
Here the operand changes the same variable to `40` and suspends on a request.
The worker saves both the original `10` and the current binding `40`.

<code-block lang="text" src="../examples/bindings/compound-saved.re"/>

When the host replies with `3`, the worker resumes the addition with `10`
and stores `13`. Reading the variable again would have produced `43`.
Restarting the worker preserves the saved operand. Delivering the same
success event twice leaves the result at `13`.

If the operand returns from the function or panics, the outer write never
runs. Earlier effects remain. This function returns the inner value `40`
before the addition can finish.

<code-block lang="text" src="../examples/bindings/compound-early-return.re"/>

## Shadowing and visibility

An assignment updates the nearest binding of that name. A declaration
in an inner block shadows the outer binding for the rest of the block.
Here the inner `count` starts with the outer value. Only the copy changes.

<code-block lang="text" src="../examples/bindings/shadowing.re"/>

Reassigning a `let` or a `for` iteration variable produces `RL2026`.
Function parameters are also immutable. Assigning to one produces
`RL2012`. To accumulate a result, declare a `var` outside the loop as in
[branches and loops](reference-loops.md).

<code-block lang="text" src="../examples/bindings/immutable-local.re"/>

If no assignment targets a `var` after its declaration, the compiler
warns with `RL2027` and execution can continue. Replace `var` with `let`
in that case. An assignment in a conditional branch counts even when
that branch does not run. A write to a shadowing variable counts only
for that inner variable. See [editor fixes for bindings](reference-editors.md#changing-a-binding).

## Choosing a binding pattern

Use a name for the entire value. If only some parts matter, bind a
[record](reference-records.md) by field name or a [product](reference-products.md)
by position. Both forms evaluate the source once.

<code-block lang="text" src="../examples/bindings/patterns.re"/>

## Scope across a wait

A local declared inside a branch belongs to that branch. To use its value
outside, return it as the block result or assign to an enclosing `var`.
During a wait, the worker preserves the live bindings. Here the old value
is read before the request, and the assignment finishes after the reply.

<code-block lang="text" src="../examples/bindings/saved-balance.re"/>
