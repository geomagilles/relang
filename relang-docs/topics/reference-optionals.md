# Optional values

Use an optional type when a value may be missing. A product can have
a price of zero or no price yet. Keep those cases distinct by declaring
the price as `Int?` and choosing a default only where you need it.

<code-block lang="text" src="../examples/optionals/display.re"/>

## Optional types

The only value of `None` is `none`. The type `Unit` has the distinct value
`unit`. Every module reserves the type name `None`, including for import
aliases. Declaring `type None = Int` produces `RL2020`.

`Int?` means `Int | None`. Repeating optionality in `(Int?)?` still yields
`Int?`, and `None?` reduces to `None`. A handle prefix binds more tightly
than the optional marker. Write `*Int?` for an optional handle and
`*(Int?)` for a handle whose result can be absent.

A required `Int` rejects `none` before execution, including through an alias.

<code-block lang="text" src="../examples/optionals/required.re"/>

## Safe navigation and defaults

Use `?.` for each field access that can start from an absent value. The
receiver runs once. If it is `none`, that step returns `none`. The compiler
still checks the field name. A field that was already optional stays optional.

Use `??` to supply a default. Only `none` selects the right operand. Values
such as `0`, `false` and an empty string pass through unchanged. The compiler
checks both sides even when it knows which one will run. Write `a ?? b ?? c`
for `a ?? (b ?? c)`. Boolean `or` binds more tightly than `??`.

<code-block lang="text" src="../examples/optionals/nested-navigation.re"/>

### Optional receivers

Use `?.` for a method on a possibly absent receiver. Use `?[` for a
possibly absent collection or an index that can be out of range. An
absent receiver skips the selector, arguments or predicate. An empty
collection is present, so the usual collection rules apply.

<code-block lang="text" src="../examples/optionals/absent-list.re"/>

Safe access applies to one step. With a list of records,
`people?[0]?.name` protects the index and the field access. A strict
`people[0]` can panic before a later `?.name` gets a chance to run.

## When a fallback suspends

A fallback can suspend. In this example only the second call needs to wait.
After resumption, evaluation continues inside the selected fallback.

<code-block lang="text" src="../examples/optionals/lazy-default.re"/>

## Unwrapping an optional

Use `??` to supply a fallback. Use postfix `!` on an optional only
when absence should stop execution. For `count: Int?` the result of
`count!` has type `Int`. The following example returns the present value.

<code-block lang="text" src="../examples/optionals/unwrap.re"/>

The operand runs once. Each suffix acts on the result of the previous
step, from left to right. Here the first `!` requires a box, then
`.count` reads an optional integer. The second `!` requires that integer.

<code-block lang="text" src="../examples/optionals/unwrap-fields.re"/>

An absent value of the same type causes an `ABSENT_OPTIONAL` panic at
the bang. The launcher reports `RL3001`. Use a presence check or `??` if
absence is expected. An outer fallback cannot catch a panic.

<code-block lang="text" src="../examples/optionals/absent.re"/>

After expanding aliases and combining repeated alternatives, the type
must include `None` and at least one other possibility. A bare `none`,
a binding of type `None` and even `None?` have no present type to extract.
The checker rejects the operation with `RL2006` before execution.
Give the binding an optional type and handle the missing case explicitly.

<code-block lang="text" src="../examples/optionals/no-type.re"/>

The same diagnostic applies when the type excludes `None`. The prefix
in `!Int` admits a failure. Use `read() catch 0` to recover or
`read() catch return` to propagate it from a fallible function.

<code-block lang="text" src="../examples/optionals/unwrap-result.re"/>

Postfix `!` removes only `None`. For `!Int?` this leaves `!Int`.
A [failure](reference-failures.md#absence-in-a-fallible-result) reaches
`catch`, but a missing integer panics before the fallback can run.

<code-block lang="text" src="../examples/optionals/absent-fallback.re"/>

When waiting for an operation, [group the wait](reference-awaitables.md#grouping-a-wait)
to choose whether to unwrap the handle or the reply.

## Narrowing after a check

Compare an optional with `none` in either order. The present branch can use
the value directly. A write that can make the value absent again ends that
guarantee. Test the new value before using it as a required operand.

<code-block lang="text" src="../examples/optionals/guard.re"/>

You can also handle absence in a separate match arm.

<code-block lang="text" src="../examples/optionals/match.re"/>

This match tests whether a count exists. Use `n: Int -> n + 1` for a present
count, or use [safe arithmetic](reference-numbers.md#parsing-integers-and-safe-arithmetic)
such as `count +? 1` to preserve absence. If the first step should produce a specific value,
track whether the counter has started with a separate `Bool`.

For example, the first item has index zero. After processing item zero,
the next index is one.

<code-block lang="text" src="../examples/optionals/cursor.re"/>
