# Numbers and arithmetic

## Numbers and digit separators

`42` is an `Int`. A decimal point or exponent gives a literal type `Float`,
so `42.0` and `42e0` are both floating-point values. You can put a single
underscore between digits, including in the exponent.

<code-block lang="text" src="../examples/numbers/exponent.re"/>

For ten, write `1_0` or `10`. The parser reads `1__0` as `1` followed by the identifier `__0`. Likewise, `1e` leaves
an identifier `e` because the exponent lacks digits. Without a separator, both forms produce
`RL1002` at the top level. Inside parentheses the extra token produces `RL1001`.

<code-block lang="text" src="../examples/numbers/incomplete-exponent.re"/>

## Choosing a representation

Use `Int` for exact counts. Integers grow beyond a machine word within
the host's resource limits. Use `Float` for binary64 calculations when
rounding is acceptable. A leading sign on the exponent belongs to the
literal. A leading minus on the whole expression negates its value.

<code-block lang="text" src="../examples/numbers/precision.re"/>

The mathematical value of `0.1` has no finite binary expansion. Round
only when the application permits it. For exact monetary counts, one
option is to store whole cents as integers.

<code-block lang="text" src="../examples/numbers/binary-fraction.re"/>

## Integer and floating-point division

Integer division discards the fractional part toward zero. The remainder
has the sign of the dividend when nonzero. Convert both operands to
`Float` before division to keep the fractional part. A cast after division
cannot recover it.

<code-block lang="text" src="../examples/numbers/division.re"/>

Dividing an integer by zero causes a panic. Use `/?` when zero is an
expected input and handle the [optional result](reference-optionals.md).
For rounding and precision see [numeric casts](reference-casts.md).

With negative operands the quotient still truncates toward zero.
For finite integer inputs with nonzero divisor, `q * divisor + remainder`
recovers the dividend. Remainder requires integer operands.

<code-block lang="text" src="../examples/numbers/negative-division.re"/>

## Parsing integers and safe arithmetic

`Int.parse(s)` takes a `String` and returns `Int?`. You can name the argument, as in `Int.parse(s: "42")`. Write one or more
ASCII decimal digits with an optional leading `+` or `-`. Leading zeros are
allowed. A single underscore can separate two digits. Whitespace, a decimal
point, an exponent or a misplaced underscore makes the text invalid.

<code-block lang="text" src="../examples/numbers/parse.re"/>

## Optional arithmetic

A safe operator accepts optional operands and returns an optional result.
An absent operand yields `none`. Each operator has the same precedence as
its strict form. Write the question mark immediately after the operator.
A trailing `?` on a whole expression, such as `(1 / 0)?`, is invalid.

<code-block lang="text" src="../examples/numbers/safe-add.re"/>

| Operation | Operand types, each optionally absent | Result |
| --- | --- | --- |
| `+?`, `-?`, `*?`, `/?`, unary `-?` | All `Int` or all `Float` | `Int?` or `Float?` respectively |
| `%?` | Two integers | `Int?` |
| `+?`, `-?`, unary `-?` | Durations | `Duration?` |
| `*?`, `/?` | A duration followed by an integer | `Duration?` |
| `+?`, `-?` | A timestamp followed by a duration | `Timestamp?` |
| `-?` | Two timestamps | `Duration?` |

A zero divisor for integer division, remainder or duration division yields
`none`, as does a time result outside the signed 64-bit millisecond range.
Floating-point arithmetic keeps IEEE 754 results, including infinity and NaN.
Mixing numeric types still causes a compile error, even if an operand could be absent.

<code-block lang="text" src="../examples/numbers/safe-divide.re"/>

<code-block lang="text" src="../examples/numbers/time-overflow.re"/>

<code-block lang="text" src="../examples/numbers/mixed-types.re"/>

The marker guards only that operator. In `1 +? (3 / 0)`, the inner division
still panics. Both operands run once, left to right, even when the first is
absent. In this worker example the `echo` provider returns its argument.
The worker waits for the reply before it can return `none`.

<code-block lang="text" src="../examples/numbers/eager-operands.re"/>

The [execution limits](reference-state-format.md) still apply. Parsing checks
the entire string's UTF-8 byte length before checking syntax, including any sign,
separators and leading zeros. Exceeding that limit or the integer magnitude
limit during evaluation suspends the worker with `ResourceLimit`. The caller
must distinguish this diagnostic from an ordinary `none` result.
