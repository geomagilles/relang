# Types and values

The checker can often infer a type from the initializer. Write
`let count = 3` when the initializer is enough to infer `Int`. Write
`let count: Int? = 3` when the binding must also admit absence.

<code-block lang="text" src="../examples/types/inference.re"/>

A Boolean has exactly two values, `true` and `false`. Conditions must
produce a Boolean. Write `count != 0` to test for a nonzero number.

## Reading a type

| Form | Examples |
| --- | --- |
| Exact `Int`, binary64 `Float` | `1_000`, `-3`, `1.5`, `2e3` |
| `Bool`, `String` | `true`, `false`, `"hello"` |
| `Bytes`, `Json` | `b"abc"`, `json("42")` |
| `Duration`, `Timestamp` | `1ms`, `5s`, `1m`, `10min`, `2h`, `now()` |
| Unit and absence | `unit`, `none` |
| Optional, union and product | `Int?`, `Int \| String`, `Int & String` |
| Fallible result | `!Int` means `Int \| Failure` |
| List and awaitable | `[Int]`, `*Int`, `Awaitable<Int, *Int>` |

Use `unit` when a computation has finished and has no information to return.
Use `none` for a missing [optional value](reference-optionals.md).
An empty list is present and contains zero items.

<code-block lang="text" src="../examples/types/absence.re"/>

[Records](reference-records.md) give components names. A [product](reference-products.md)
holds both values and a union accepts either alternative. Use [lists](reference-lists.md)
for positions and [maps](reference-maps.md) for keys. An [awaitable](reference-awaitables.md)
represents an operation whose outcome may arrive later. Use
`Awaitable<T, S>` to [keep the source type](reference-awaitables.md#keeping-the-source-type)
or `*T` to expose only the successful result type.

## How types combine

A type annotation describes the values a destination accepts. The same
check applies at a binding, a parameter, a field and a function result.
Changing the destination from `Int` to `Int | String` permits two kinds
of value. It does not convert an integer into text.

<code-block lang="text" src="../examples/types/union.re"/>

Read a compound type from the inside out. Parentheses make the part
affected by each marker explicit.

| Type | Meaning |
| --- | --- |
| `[Int?]` | A list whose individual positions can be absent |
| `[Int]?` | A list that can itself be absent |
| `!*Int` | An integer handle or a failure obtaining it |
| `*!Int` | A handle whose [result can be a failure](reference-awaitables.md#missing-handles-and-absent-replies) |
| `*Int?` | An optional handle to an integer |
| `*(Int?)` | A handle whose successful result may be absent |
| `!Int?` or `!(Int?)` | An integer, absence or a failure |
| `![Int]` | A list of integers or a failure |
| `[!Int]` | A list whose individual items may be failures |
| `!(Int & String)` | A complete pair or a failure |
| `(Int & String)?` | Absence or a complete pair |

Use [pattern matching](reference-match.md) to select a union alternative.
Use [optional navigation](reference-optionals.md) when only absence needs
special treatment. A [failure fallback](reference-failures.md#choosing-a-fallback)
applies to the whole result. It can replace a failed `![Int]`. For `[!Int]`,
inspect each item separately because the list itself cannot fail.

## Checking values from a host

A provider may return different values on different calls. Put an
annotation where the reply first becomes data your program relies on.
The runtime checks nested elements as well as the outer container.
A reply of `[7]` fails a `[Float]` check even though each integer could
be converted explicitly.

<code-block lang="text" src="../examples/types/typed-reply.re"/>

## Type expansion limits

The current checker allows up to 4,096 nodes and 128 levels in an
expanded type. A repeated alias counts each time it appears. For example,
`type Pair = Int & Int` contributes both integers each time you use
`Pair`. A short sequence of aliases that repeatedly pairs the previous
type with itself can reach the limit quickly. Prefer a list for a
variable number of similar items or named records for nested structures.

## Numeric limits

An `Int` can exceed 64 bits. Durations use signed 64-bit milliseconds.
A duration literal outside this range produces `RL2021` after scaling.
A strict unary `-` directly on the literal counts toward the range check.
A safe operator cannot rescue an out-of-range literal. For example,
`-? 9223372036854775808ms` fails during checking, while
`-? (-9223372036854775808ms)` yields `none` at runtime.

<code-block lang="text" src="../examples/types/minimum.re"/>

<code-block lang="text" src="../examples/types/large-integer.re"/>

<code-block lang="text" src="../examples/types/duration-limit.re"/>
