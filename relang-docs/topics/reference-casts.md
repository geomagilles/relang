# Numeric casts

Use `as` when a value must convert and `as?` when a mismatch should
yield `none`. For example, a count must be a whole number. Converting
`1.5` to `Int` never truncates it to `1`.

<code-block lang="text" src="../examples/casts/optional-cast.re"/>

To convert between numeric types, target `Int`, `Float` or an alias
of either type. Each cast evaluates its operand once. A strict cast returns
the target type. An optional cast accepts an optional operand and returns
the optional target type. A missing operand stays absent. Write `as? Int`
as two tokens. Writing `as Int?` changes the target type.

An identity cast preserves the value when the source and target have
the same normalized type. This rule also applies to nonnumeric values.

<code-block lang="text" src="../examples/casts/identity.re"/>

| Input and target | Result |
| --- | --- |
| `Int` to `Int`, `Float` to `Float` | Keep the original value, including the sign of floating-point zero. |
| `Int` to `Float` | Round to the nearest binary64 value. Break ties toward the even significand. Overflow yields signed infinity, including with `as?`. |
| `Float` to `Int` | Convert a finite whole number exactly. A fraction, infinity or NaN causes a panic with `as` and returns `none` with `as?`. |

Unary minus binds before a cast. Casts apply from left to right and bind
before multiplication and addition. Arithmetic requires operands of the
same numeric type. Write `5.0 / 2.0` or `(5 as Float) / 2.0` for a
fractional result.

<code-block lang="text" src="../examples/casts/precedence.re"/>

## Choosing between a cast and a parser

A numeric cast operates on a number you already have. For decimal text
use [Int.parse](reference-numbers.md#parsing-integers-and-safe-arithmetic).
A type test such as `value is Int` asks about the current value without
changing it. On a fractional value, use `as?` to let the caller decide
whether to reject the input or supply a fallback.

<code-block lang="text" src="../examples/casts/fallback.re"/>

The strict form panics with `INVALID_NUMERIC_CAST` at the cast. The
launcher reports a runtime diagnostic. An outer `??` cannot intercept it.

<code-block lang="text" src="../examples/casts/fractional-panic.re"/>

Group a cast before applying field access, indexing or postfix `!`.
For example, `(value as? Int)!` unwraps the optional conversion result
and [panics on absence](reference-optionals.md#unwrapping-an-optional).

## Exact values and rounding

An integer converted back from `Float` reflects the stored binary64 value.
Keep the original `Int` when adjacent values must remain distinct.

<code-block lang="text" src="../examples/casts/rounding.re"/>

A `Float` can already be a whole number even when its decimal spelling
is very short. The closest binary64 value to 10³⁰ is slightly larger
than 10³⁰. Converting it to `Int` preserves every digit of that value.

<code-block lang="text" src="../examples/casts/large-exponent.re"/>

The [integer magnitude limit](reference-state-format.md) applies to both
forms. For example, with an eight-bit limit, `256.0 as? Int` reports
`ResourceLimit` because 256 needs nine bits. A caller must distinguish
this host diagnostic from a missing result.

## Choosing a supported conversion

The checker rejects unsupported pairs with `RL2022` even with `as?`.
For example, a cast cannot [recover a hidden handle source](reference-awaitables.md#choosing-an-annotation).
To read an integer from text, use `Int.parse`. The spelling `as!` is invalid.

<code-block lang="text" src="../examples/casts/text-target.re"/>

<code-block lang="text" src="../examples/casts/invalid-operator.re"/>

The checker needs a known numeric type. Give a missing reading a type
such as `Float?` before using `as? Int`. A bare `none` carries no
numeric type. The checker can also trace the fields of list items.

<code-block lang="text" src="../examples/casts/predicate.re"/>

For a provider reply, declare the numeric result type before converting.
Here the `echo` provider returns the original `Float`. The worker waits
for the reply before it converts the whole number to `Int`.

<code-block lang="text" src="../examples/casts/provider.re"/>
