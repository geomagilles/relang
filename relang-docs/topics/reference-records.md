# Records and constructors

A record groups related values under one type. The name before the
parentheses selects the constructor. The names after the dots select fields.

<code-block lang="text" src="../examples/records/book.re"/>

## Construction order

Declare a record with `type` and call its name to construct a value. Read a field
with `.`. Give positional arguments first, then labeled arguments in any order.
Each field accepts one value. Omit a field if it has a default or an optional
type. A declared default takes precedence over `none`. Write `Marker()` for a
fieldless record. Constructors use the same argument rules for variants and signals.

Supplied arguments run once in written order. Omitted defaults then run in
declaration order and can read earlier fields. A suspension in either phase
keeps the values already computed. A field default cannot use `return` or
propagate a failure with `catch return` out of the constructor. Handle early exits in
a function. Constructors follow the [positional name rule](reference-functions.md#matching-positional-names).
For repeated field types, use labels or matching bare identifiers to avoid `RL2023`.

Keep braces for declarations and bindings. `Order { id: 42 }` is invalid.
`Order { id }` in expression position supplies a trailing lambda, which a
constructor cannot accept.

### Supplying or omitting a field

A default expression can refer to an earlier field. Supplying a value
explicitly bypasses the default, even when the value is `none`. A worker
can suspend while computing an omitted field. It resumes with the earlier
fields intact.

<code-block lang="text" src="../examples/records/suspended-default.re"/>

Supply every required field. In the next example the name alone is
insufficient. Use `User(name: "Lee", age: 30)` or choose an optional
field if the age can be unknown.

<code-block lang="text" src="../examples/records/required-field.re"/>

### Recursive data

A field can refer to its enclosing record type. An optional field makes
it possible to end the chain. This is different from a recursive type
alias, which would need to expand indefinitely.

<code-block lang="text" src="../examples/records/recursive.re"/>

## Variants and aliases

A union alias lists alternatives. Construct a concrete record such as
`Pending()` or `Paid(42)`. The same record may occur in multiple unions.
The alias has no constructor of its own.

Give a list of different records a common element type, as in
`let items: [Status] = [Pending(), Paid(42)];`. You can omit the annotation
when an element already has type `Status` or `Status?`. Adding `none` makes
the element type optional. It does not choose a union for the records.

Import or re-export public records and union aliases independently. Import
`Paid` to call its constructor. Import `Status` to name the whole union.
Adding another alias such as `type Result = Status | String` leaves
`Status` unchanged.

<code-block lang="text" src="../examples/records/variants.re"/>

### Reading a common field

You can read a field directly on a union when every alternative has it.
A field unique to one record needs a [type test](reference-match.md#type-tests-and-bindings)
or a matching arm first.

<code-block lang="text" src="../examples/records/common-field.re"/>

## Field bindings

Use [`signal`](reference-operations.md#signals) to declare a signal record for the worker.

Extract fields with `let { id, note } = order`. The checker uses the static
type of the value or loop element. Choose distinct fields in any order and
omit the type name before the braces. For an optional or a union, narrow
the value to a single record first. With `var`, reassigning an extracted
local leaves the original record unchanged.

A binding annotation checks the whole value. For example, `let { id }: Order = reply`
checks an untyped host reply against `Order` before reading `id`. A mismatched
record fails that check. For a `Json` source, decode it explicitly with
`let { id } = reply as Order`.

<code-block lang="text" src="../examples/records/field-bindings.re"/>

See [decoding JSON records](reference-decoding.md) for data from outside the program.
