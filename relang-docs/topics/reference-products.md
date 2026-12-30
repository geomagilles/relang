# Products and unions

A product holds both components in order. Write `Int & Int` in a type and
`(2 & 2)` in an expression. The two positions remain distinct even when
their values are equal. A type alias gives an existing type another name.
An alias cannot refer to itself, even through other aliases.

<code-block lang="text" src="../examples/products/sum.re"/>

## Grouping and destructuring

The inner parentheses construct one argument. To pass two arguments,
use a comma. A longer product groups from the left, so `(1 & 2 & 3)`
means `((1 & 2) & 3)`. The shape of a binding must match the value.

<code-block lang="text" src="../examples/products/grouping.re"/>

<code-block lang="text" src="../examples/products/wrong-shape.re"/>

A loop can split each element into fresh immutable names.

<code-block lang="text" src="../examples/products/loop.re"/>

## Keeping earlier components during a wait

A product evaluates its components in source order. The worker preserves
completed components while a later component waits. Bind the pair after
construction to give the positions useful names.

<code-block lang="text" src="../examples/products/saved-pair.re"/>

## Union types

A union holds one alternative. Type `&` binds more tightly than `|`, so
`String & Int | None` means a pair or absence. Write `String & (Int | None)`
to make only the second component optional. Repeated alternatives collapse
after alias expansion, regardless of order. `Int | Float` keeps both numeric
types distinct.

<code-block lang="text" src="../examples/products/alias.re"/>

See [state formats](reference-state-format.md) for a product whose final
component waits for a reply.

Use [matching](reference-match.md) to handle each alternative. For a union
of named variants, see [record constructors](reference-records.md).

## Taking apart a union of pairs

If every alternative has two components, you can bind their positions
directly. Each name then admits the possible types at its position.
When even one alternative is a non-product, handle that case first.

<code-block lang="text" src="../examples/products/union-pairs.re"/>

An alias introduces a spelling for a type. It cannot distinguish two
identifiers that both alias `Int`. For that distinction use two named
[record types](reference-records.md), each with an integer field.
