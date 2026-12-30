# Maps and JSON objects

Use `Map<K, V>` when you need immutable key lookup. Keys are `String` or
`Int`. An annotation, parameter or record field tells the checker to build a
map, including for an empty object. Use `put` to produce an updated map.
The original keeps its entries. A replacement keeps its position.

<code-block lang="text" src="../examples/maps/replace.re"/>

## Choosing keys and values

In `Map<K, V>` the key type `K` is fixed. A numeric key and its printed
spelling belong to different maps. `put(key, value)` returns another
`Map<K, V>`. A lookup returns `V?`. Use an explicit type on an empty
object to establish which operations are available.

<code-block lang="text" src="../examples/maps/computed-key.re"/>

If you leave the annotation off `{}`, you get a JSON object. You cannot
add a computed map key to it. Start with a typed empty map instead.

## Looking up a key

Both `stock[key]` and `stock?[key]` return an optional value. A missing
key and a stored `none` both yield `none`. The first spelling requires a
present map and key. The second skips the key expression on an absent map.
An empty map still evaluates the key. An absent receiver also skips both
arguments of `?.put`.

<code-block lang="text" src="../examples/maps/skipped-key.re"/>

Literal keys cannot be computed or interpolated. Escape a dollar sign in
a string key as `\$`. Use `put` for computed keys. Map keys must be unique
after decoding, so `1` and `01` conflict.

<code-block lang="text" src="../examples/maps/duplicate-key.re"/>

## Presence and equality

A lookup alone cannot distinguish a missing key from a stored `none`.
[Map equality](reference-operators.md#structural-equality) can. It also
ignores the order in which you added the entries.

<code-block lang="text" src="../examples/maps/stored-none.re"/>

## Building a JSON object

With no map context, a string-key object is `Json`. JSON objects keep
repeated names in source order.

<code-block lang="text" src="../examples/maps/duplicate-json.re"/>

In a match arm,
`{}` is an empty block. Use `({})` for an empty object. A nonempty
object with a quoted key needs no extra parentheses.

<code-block lang="text" src="../examples/maps/object-arm.re"/>

JSON construction preserves exact integers and existing JSON numbers.
A finite Float uses its shortest round-tripping decimal representation.
Both signed zeros become zero. An infinite value or NaN causes a
`NONFINITE_JSON` panic at insertion before any enclosing request is sent.

## Inserting JSON text

`json(text: String): Json` wraps text as a JSON value. Use it for an
array, scalar or object supplied as text. A string field in an object
remains a string, even if it looks like a number. Use `json` when you
intend to insert the encoded number instead.

<code-block lang="text" src="../examples/maps/json-text.re"/>

Wrapping text alone does not validate it. Inserting a fragment into
another object requires one complete JSON value. Here the second number
makes the fragment invalid. Use `json("[1,2]")` for two elements.

<code-block lang="text" src="../examples/maps/malformed-json.re"/>

For a known record shape, [decode the JSON value](reference-decoding.md)
before reading fields.
