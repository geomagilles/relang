# Decoding JSON records

Use `as` to decode a JSON object into a [declared record](reference-records.md). The decoder
matches fields by name, ignores extra fields and visits nested records
and lists. A missing or null optional field becomes `none`. Every required
field must be present, even if its constructor has a default.

<code-block lang="text" src="../examples/decoding/extra-fields.re"/>

## Handling a mismatch

With `as?`, an absent source or a mismatched field makes the entire
conversion return `none`. This includes a supplied but invalid optional
field. The implementation treats repeated occurrences of a declared
field as a mismatch. A required `Json` field retains JSON null.

<code-block lang="text" src="../examples/decoding/fractional-input.re"/>

A strict mismatch panics at `as`. For example, the same fractional
count produces `INVALID_RECORD_CAST`. The diagnostic identifies
`$.lines[0].count`, the expected type and the observed JSON kind.
It omits the input value. List indices start at zero.

<code-block lang="text" src="../examples/decoding/strict-mismatch.re"/>

## Decoding and constructor defaults

Use a constructor to compute defaults for values created in ReLang. A
decoder checks the input independently. Here the same missing `quantity`
that triggers a constructor default makes decoding fail.

<code-block lang="text" src="../examples/decoding/constructor-default.re"/>

To apply a business default to external data, make the incoming field
optional and choose the fallback after decoding. Keep a malformed record
distinct from a valid record with a missing field.

<code-block lang="text" src="../examples/decoding/optional-input.re"/>

## Supported field types

Use `String`, `Bool`, `Int`, `Float`, `Json`, nested records, lists
and optional fields. Integer fields require an exact whole number.
Both `1e3` and `1000.0` qualify. Float fields round once to the nearest
binary64 value, with ties to even. Overflow yields signed infinity.
Exact zero becomes positive zero. A nonzero value that rounds to zero
keeps its sign. Numeric resource limits still apply with `as?`.

<code-block lang="text" src="../examples/decoding/rounding.re"/>

The checker rejects nondecodable targets, including a handle nested
inside a list, before evaluating the source.

<code-block lang="text" src="../examples/decoding/invalid-target.re"/>

## Decoding a reply after restart

Give a dynamic provider reply a checked `Json` type before decoding.
The worker resumes at the wait. The cast then validates the nested
record before any field is used.

<code-block lang="text" src="../examples/decoding/saved-reply.re"/>
