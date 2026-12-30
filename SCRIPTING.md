# Working with ReLang scripts

## Run a Program

```bash
# Build the interpreter
./gradlew :relang-runner:installDist

# Define a shortcut to its launcher for this shell session
relang() { ./relang-runner/build/install/relang-core/bin/relang-core "$@"; }
```

Save the following as `hello.re` at the repository root.

[Source](examples/guides/greeting.re)

```relang
let greeting = "Hello, ReLang!";
greeting
// Result: Hello, ReLang!
```

```bash
relang hello.re

# Start the REPL
relang
```

## Run a named function

Save this module as `orders.relang`. Each declaration belongs to the module.
The launcher calls the selected function after validating its arguments.

[Source](examples/orders.relang)

```relang
// Module: orders.total [4]
const PRICE = 3
fn total(quantity: Int): Int = PRICE * quantity
// Result: 12
```

```bash
relang --entry orders.total --args '[4]' orders.relang
```

The file's parent is the default source root. With `--root src`, the file
`src/shop/orders.relang` defines `shop.orders` and the entry becomes
`shop.orders.total`. Omit `--entry` to call the module's `main` function.
Imports use that same root. For example, `import price as cost from shop.items`
loads `src/shop/items.relang` and makes `cost()` available locally.
See [imports and re-exports](relang-docs/topics/reference-modules.md#imports-and-re-exports)
for a three-file example and the [launcher reference](relang-docs/topics/reference-cli.md)
for argument types and recovery.

## Local bindings

Use `let` for immutable bindings and `var` for locals you reassign.
The keyword `var` is reserved and cannot be used as a name.
Parameters and loop variables are immutable. To update a copy, declare
a separate local.

[Source](examples/guides/next.re)

```relang
fn next(previous: Int): Int {
    var count = previous;
    count = count + 1;
    count
}
next(41)
// Result: 42
```

The last `count` reads the updated value. Ending the function after
the assignment would yield `unit` and conflict with its `Int` result.
See [lines and block results](relang-docs/topics/reference-source.md#lines-and-block-results)
for the rule and [local bindings](relang-docs/topics/reference-bindings.md)
for shadowing and the warning for a `var` that is never reassigned.

## Construct a record

Call the type name. Supply required fields once and name any arguments that
come after a labeled argument. Defaults run after the supplied arguments.

[Source](examples/guides/line.re)

```relang
type Line { price: Int, quantity: Int = 1 }
let item = Line(7, quantity: 3);
let { price, quantity } = item;
price * quantity
// Result: 21
```

See [records and lists](relang-docs/topics/reference-records.md)
for optional fields and loop bindings.

## Split a product into local names

A type alias names an existing type. Here `PriceAndCount` keeps the price
first and the quantity second. Use parentheses around a product value
and around the names that receive its parts.

[Source](examples/guides/product.re)

```relang
type PriceAndCount = Int & Int
let line: PriceAndCount = (7 & 3);
let (price & quantity) = line;
price * quantity
// Result: 21
```

Run `relang examples/line-items.re` to try the same binding in a loop.
See [products and unions](relang-docs/topics/reference-products.md)
for nested pairs, optional values and grouping.

## Parsing a count

`Int.parse` returns an optional integer. Use `+?` to add one when parsing
succeeds and preserve `none` when the text is invalid.

[Source](examples/guides/parse-count.re)

```relang
let count = Int.parse("1_999");
count +? 1
// Result: 2000
```

See [parsing integers and safe arithmetic](relang-docs/topics/reference-numbers.md#parsing-integers-and-safe-arithmetic)
for the accepted text, evaluation order and resource limits.

## Checking a floating-point count

Use `as? Int` to accept only whole numbers. An absent reading stays absent.
A fractional reading also yields `none`.

[Source](examples/guides/optional-cast.re)

```relang
let reading: Float? = 2.5;
reading as? Int
// Result: none
```

Run `relang examples/counts.re` to try several readings. See
[numeric casts](relang-docs/topics/reference-casts.md)
for strict conversion, rounding and execution limits.

## Upgrading scripts

Separate statements on one line with `;`, including after a loop or conditional.
For example, write `while ready { run() }; finish()` or move `finish()` to the next line.

Keep quoted strings on one line. Replace physical line breaks with `\n` or `\r\n`.
Escape literal dollars in strings. For example, `"\$x"` preserves the text
`$x`. The spelling `"$x"` now inserts the value of `x` through
[string interpolation](relang-docs/topics/reference-strings.md#string-interpolation).

Use `42.0` or `42 as Float` for a `Float` parameter, binding or return value.
The checker rejects mixed arithmetic. Use an explicit cast at the point
where you want rounding to happen. The keyword `as` is reserved.
Replace repeated separators such as `1__0` with `1_0`.

An untyped value can come from a host reply. If a helper returns one, a typed caller can report `RL2001`
because the inferred result is `Unknown`. Declare the helper's result type
so the runtime checks the value before returning it to the caller.
The following examples use a [worker](relang-runner/README.md) with an
`echo` provider that returns its argument.

[Source](examples/guides/typed-reply.re)

```relang
fn read(): Int = await request("echo", 1, 1, 5s)
let n: Int = read();
n
// After resume: 1
```

When an `if`, a `match` or a list combines known and untyped values,
the inferred type can include `Unknown`. Arithmetic may then fail with
`RL2006`, or a condition with `RL2013`. Declare the expected type on the
binding or helper result before using it. For a condition, use `Bool`.
Here the `Int` annotation checks the reply before addition. A string
reply would fail at the binding with `RL3001`.

[Source](examples/guides/cached-reply.re)

```relang
let cached = 1 == 2;
let x: Int = if cached { 1 } else { await request("echo", 2, 1, 5s) };
x + 1
// After resume: 3
```

For a status message, annotate the helper or the binding that selects
between the message and a default. For a list, declare its element type
before using a predicate that needs a specific type.

[Source](examples/guides/typed-list.re)

```relang
fn describe(status: String): String = status
let status = "offline";
let ok = 1 == 2;
let text: String = if ok { "ok" } else { status };
let xs: [Int] = [1, await request("echo", 2, 1, 5s)];
text == describe(status) and xs.any { it > 1 }
// After resume: true
```

If `timer` reports `RL2024` for a reply, give the argument a static type.
For example, use `let d: Duration = await reply; timer(d)`.
The label `d:` alone cannot establish the type. For an absolute deadline,
declare the value as `Timestamp`.

Review block bodies with a result annotation and make each exit match it.
See [functions and arguments](relang-docs/topics/reference-functions.md)
for defaults, call order and warnings on repeated positional types.

Replacing a condition with `true` or `false` can narrow the inferred type of
an `if` or `match` result. If you copy that value or return it from a function,
a later assignment that used to work can now fail with `RL2001`. For example,
`var count = initialCount()` below would infer `Int`. Declare `count` as `Int?`
so it can also hold `none`.

[Source](examples/guides/initial-count.re)

```relang
fn initialCount() = if true { 1 } else { none }
var count: Int? = initialCount();
count = none;
"$count"
// Result: none
```

The same narrowing can occur when the skipped branch contains an empty
list or an untyped `await`. Annotate the variable you reassign with all the
types it needs, such as `Int | String` for a scalar or `[Int | String]` for
a list. If the choice depends on an input, keep the condition in terms of
that input so both branches contribute to inference.

If a counter starts at zero, replace `let count: Int = none` with
`let count: Int = 0`. If absence is meaningful, see
[optional values](relang-docs/topics/reference-optionals.md)
for how to preserve it during arithmetic or track it separately.

Both `1m` and `1min` mean one minute. Before upgrading, check for numbers directly
followed by identifiers, including numbers with digit separators such as `1_0m`.
Use a newline or semicolon where you intended separate statements.
See [duration literals](relang-docs/topics/reference-time.md#duration-literals)
for examples. Keep the matching build for executions already in progress.
