# Language syntax in this build

This page describes the current interpreter. Use the [implementation inventory](https://github.com/geomagilles/relang/blob/specs/development/LANGUAGE.md)
to check coverage across hosts. The target v0.1 specification describes additional forms.

## Source files

In a `.re` script, declare types before functions and top-level statements. The launcher evaluates
top-level code in source order. The last expression can supply a result.
Use `//` for a line comment. Separate consecutive statements with a newline or `;`.
On one line, write `let x = 1; x + 2`. This also applies after a control block,
as in `if ready { run() }; finish()`. A trailing `;` leaves the result unchanged.
An expression can still span lines, and `else` belongs to the preceding `if`.

```relang
let x = 1; x + 2;
// Result: 3
```

```relang
let x = 1 x + 2
// Error: RL1002
```

```relang
fn scale(x: Int, by: Int = 2): Int = x * by;
scale(x: 21)
// Result: 42
```

## Modules

A `.relang` file contains declarations. Put executable statements inside functions.
The [launcher](reference-cli.md) selects one function by its qualified name.
For example, saving this module as `orders.relang` makes `orders.main` the default entry.

```relang
// Module: orders.main
private const PRICE: Int = 3
private fn total(n: Int): Int = PRICE * n
fn main(): Int = total(2)
// Result: 6
```

A `const` initializer must be a scalar literal. You can omit its type annotation.
Interpolation, calls and computed expressions are invalid initializers and produce
`RL2020`. Constants are immutable. Use `private` to keep a declaration local to
the module. Selecting a private function as an entry fails before execution.

### Imports and re-exports

An import reads a public name from another module. Add `as` to choose a local
name. To make a declaration available through another module, use `export`
with a `from` path. A re-export cannot expose a private declaration.

Save each section below in the file indicated by its comment, relative to `src/`.
The launcher reads `shop.items` from `src/shop/items.relang`. Both calls reach the
same function. Only code inside `shop.items` can refer to `UNIT_PRICE` directly.

```relang
// Module: orders.main
// File: shop/items.relang
private const UNIT_PRICE: Int = 21
fn price(): Int = UNIT_PRICE

// File: catalog.relang
export price as retail from shop.items

// File: orders.relang
import price as cost from shop.items
import * as Catalog from catalog
fn main(): Int = cost() + Catalog.retail()
// Result: 42
```

```bash
relang --root src src/orders.relang
```

Use `import * as Catalog from catalog` to group public names under a namespace.
With `import * from catalog`, you call `retail()` directly. If two wildcard imports
introduce the same name, select names explicitly and give them distinct aliases.
Every import and re-export requires a `from` path. Cycles, missing modules and
duplicate bindings fail before the entry runs.

## Lines and block results

Start a call's opening parenthesis on the same line as the function name.
A leading dot can continue a chain on the next line. The parser reads
the longest expression allowed by these rules.

A minus at the start of a new line begins a separate expression.
In this script the last expression negates `2`.

```relang
7
-2
// Result: -2
```

For subtraction across lines, put `-` or `-?` after the left operand.
At the start of a new line, either operator negates the following value.
This holds inside parentheses, lists, call arguments, record fields and
collection predicates. The following grouping produces a syntax error
because the leading minus starts a second expression.

```relang
let difference = (7
    -2);
difference
// Error: RL1001
```

Move the minus to the end of the first line.

```relang
(7 -
    2)
// Result: 5
```

A block or script that reaches its end yields its final expression.
An empty block or one ending in a declaration, assignment, loop or
`if` without `else` yields `unit`. Use both branches when an `if`
must supply a value. End a block with a read of a local to yield its value.

```relang
fn amount(): Int {
    let n = 7;
    n
}
amount()
// Result: 7
```

```relang
fn amount(): Int { let n = 7 }
amount()
// Error: RL2001
```

Start a return value on the same line as `return`. A bare `return` exits
the function with `unit`. Start any following statement on a new line.
The parser rejects `return total += 1`, `return total = 1` and
`return let x = 1`. To return an updated value, assign it first and
then write `return total`.

```relang
fn stop(): Unit {
    return
    7
}
stop()
// Result: unit
```

## Local bindings

Declare a name with `let` to keep its value fixed or with `var` to allow
reassignment. The keyword `var` cannot be used as an identifier.
Both declarations require an initializer. An assignment
must match the declared or inferred type. For example, a `Float` variable
accepts `2.0` or `2 as Float`. Assigning `2` produces `RL2001`.

```relang
var price: Float = 1.5;
price = 2 as Float;
price
// Result: 2.0
```

An assignment updates the nearest binding of that name. A declaration
in an inner block shadows the outer binding for the rest of the block.
Here the inner `count` starts with the outer value. Only the copy changes.

```relang
let count = 10;
let updated = if true {
    var count = count;
    count = count + 1;
    count
} else { 0 };
"$count, $updated"
// Result: 10, 11
```

Reassigning a `let` or a `for` iteration variable produces `RL2026`.
Function parameters are also immutable. Assigning to one produces
`RL2012`. To accumulate a result, declare a `var` outside the loop as in
[operators and control flow](#operators-and-control-flow).

```relang
let count = 1;
count = 2;
// Error: RL2026
```

If no assignment targets a `var` after its declaration, the compiler
warns with `RL2027` and execution can continue. Replace `var` with `let`
in that case. An assignment in a conditional branch counts even when
that branch does not run. A write to a shadowing variable counts only
for that inner variable.

### Compound assignment

A compound assignment reads a `var` and writes the result back to it.
Each operator is a single token. The target must be a variable name.
Fields and indexed elements cannot be targets. Assignments are statements,
so they cannot be chained or used as values.

```relang
fn adjust(): Int {
    var total = 10
    total += 2 * 3
    total -= 1
    total *= 2
    total /= 3
    total %= 4
    return total
}
adjust()
// Result: 2
```

The same [strict arithmetic rules](#operators-and-control-flow) apply as
in `total = total + (2 * 3)`. The result must fit the variable's type.
For example, `delay *= 2` works for a duration. An integer variable cannot
take a floating-point increment. Integer division or remainder by zero
panics at `/=` or `%=`. A failure inside the right operand keeps its
own location.

```relang
var total = 10
total += 0.5
// Error: RL2006
```

The update saves the original value before evaluating the right operand.
Here the inner assignment sets `total` to `40`, then execution suspends.
When the request returns `3`, the addition uses the saved `10` and writes
`13` once. If the operand exits early or panics, the outer write never
runs. Effects already performed by the operand remain in place.

```relang
var total = 10
total += if true {
    total = 40
    let reply: Int | Failure = await request("echo", 3, 1, 5s)
    reply!
} else { 0 }
total
// After resume: 13
```

## Functions and arguments

Declare the type of each parameter. A function can use an expression body or a
block. An explicit result type applies to both an explicit `return` and the
result of a block that reaches its end. Omit the result type to infer it for a
nonrecursive function. Function names are unique.

A result annotation must admit every possible return, including a failure
returned directly or propagated with postfix `!`. Write `!Int` or
`Int | Failure` for an integer result that can fail. The checker infers
both alternatives if you omit the annotation.

Awaiting a typed handle such as `*Int` yields `!Int`. A provider reply
from an untyped `request` has no declared result type. The runtime checks
it against the receiving binding or return annotation. Use `!Int` to
admit either an integer or a failure before choosing a fallback.

Supply positional arguments first, then named arguments in any order. Each
parameter can receive one argument. Only a declared default allows omission,
including for parameters with optional types. An earlier parameter can have a
default even when a later one is required.

```relang
fn add(base: Int = 1, amount: Int, extra: Int = base): Int = base + amount + extra;
add(amount: 2)
// Result: 4
```

The function evaluates supplied arguments once in the order written, then
evaluates omitted defaults in parameter order. A default can read earlier
parameters. This order also applies when an argument or default suspends.

The compiler groups positional arguments by declared parameter type after
expanding aliases, even when the arguments are far apart. For each group of
two or more, every argument must be a bare identifier that matches its
parameter name exactly, including case, to avoid warning `RL2023`. Named
arguments and omitted defaults stay outside these groups.

```relang
type Centimes = Int
fn ligne(prix: Centimes, quantite: Int): Centimes = prix * quantite

let prix = 1250;
let quantite = 2;
ligne(prix, quantite)
// Result: 2500
```

Both parameters have type `Int` after alias expansion. The names match, so
the call is silent. Swapping them to `ligne(quantite, prix)` still gives
`2500` because multiplication hides the swap, but the compiler warns.
Parentheses in `ligne((prix), quantite)` also trigger the warning.

One warning covers all affected groups in a call. The compiler suggests
labels from the first affected argument through the last positional argument.
Check the mapping before adding labels. Arguments still bind by position and
run in source order.

```relang
fn pick(left: Int, caption: String, right: Int): Int = left;
pick(1, "example", right: 2)
// Result: 1
```

## Values and type notation

| Form | Examples |
| --- | --- |
| Exact `Int`, binary64 `Float` | `1_000`, `-3`, `1.5`, `2e3` |
| `Bool`, `String` | `true`, `false`, `"hello"` |
| `Bytes`, `Json` | `b"abc"`, `json("42")` |
| `Duration`, `Timestamp` | `1ms`, `5s`, `1m`, `10min`, `2h`, `now()` |
| Unit and absence | `unit`, `none` |
| Optional, union and product | `Int?`, `Int \| String`, `Int & String` |
| Fallible result | `!Int`, `!Int?`, `!(Int & String)` |
| List and awaitable | `[Int]`, `*Int` |

An `Int` can exceed 64 bits. Durations use signed 64-bit milliseconds.
A duration literal outside this range produces `RL2021` after scaling.
A strict unary `-` directly on the literal counts toward the range check.
A safe operator cannot rescue an out-of-range literal. For example,
`-? 9223372036854775808ms` fails during checking, while
`-? (-9223372036854775808ms)` yields `none` at runtime.

```relang
-9223372036854775808
// Result: -9223372036854775808
```

```relang
9223372036854775808
// Result: 9223372036854775808
```

```relang
9223372036854775807h
// Error: RL2021
```

## Numbers and digit separators

`42` is an `Int`. A decimal point or exponent gives a literal type `Float`,
so `42.0` and `42e0` are both floating-point values. You can put a single
underscore between digits, including in the exponent.

```relang
1_2.5e+0_1
// Result: 125.0
```

In older scripts, replace `1__0` with `1_0` to keep the value ten. The parser
now reads `1__0` as `1` followed by the identifier `__0`. Likewise, `1e` leaves
an identifier `e` because the exponent lacks digits. Without a separator, both forms produce
`RL1002` at the top level. Inside parentheses the extra token produces `RL1001`.

```relang
let e = 7;
(1e)
// Error: RL1001
```

## Parsing integers and safe arithmetic

`Int.parse(s)` takes a `String` and returns `Int?`. You can name the argument, as in `Int.parse(s: "42")`. Write one or more
ASCII decimal digits with an optional leading `+` or `-`. Leading zeros are
allowed. A single underscore can separate two digits. Whitespace, a decimal
point, an exponent or a misplaced underscore makes the text invalid.

```relang
(Int.parse("-00_42") & Int.parse("1__0") & Int.parse(" 42"))
// Result: ((-42 & none) & none)
```

A safe operator accepts optional operands and returns an optional result.
An absent operand yields `none`. Each operator has the same precedence as
its strict form. Write the question mark immediately after the operator.
A trailing `?` on a whole expression, such as `(1 / 0)?`, is invalid.

```relang
Int.parse("18446744073709551615") +? 1
// Result: 18446744073709551616
```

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

```relang
1 /? 0
// Result: none
```

```relang
9223372036854775807ms +? 1ms
// Result: none
```

```relang
Int.parse("bad") +? 2.0
// Error: RL2006
```

The marker guards only that operator. In `1 +? (3 / 0)`, the inner division
still panics. Both operands run once, left to right, even when the first is
absent. In this worker example the `echo` provider returns its argument.
The worker waits for the reply before it can return `none`.

```relang
fn read(): Int = await request("echo", 2, 1, 5s)
Int.parse("bad") +? read()
// After resume: none
```

The [execution limits](reference-state-format.md) still apply. Parsing checks
the entire string's UTF-8 byte length before checking syntax, including any sign,
separators and leading zeros. Exceeding that limit or the integer magnitude
limit during evaluation suspends the worker with `ResourceLimit`. The caller
must distinguish this diagnostic from an ordinary `none` result.

## Numeric casts

Use `as` when a value must convert and `as?` when a mismatch should
yield `none`. For example, a count must be a whole number. Converting
`1.5` to `Int` never truncates it to `1`.

```relang
type Count = Int
let reading: Float? = 42.0;
let missing: Float? = none;
(reading as? Count & 1.5 as? Count & missing as? Count)
// Result: ((42 & none) & none)
```

To convert between numeric types, target `Int`, `Float` or an alias
of either type. Each cast evaluates its operand once. A strict cast returns
the target type. An optional cast accepts an optional operand and returns
the optional target type. A missing operand stays absent. Write `as? Int`
as two tokens. Writing `as Int?` changes the target type.

An identity cast preserves the value when the source and target have
the same normalized type. This rule also applies to nonnumeric values.

```relang
type Name = String
let name = "Ada" as Name;
name as? String
// Result: Ada
```

| Input and target | Result |
| --- | --- |
| `Int` to `Int`, `Float` to `Float` | Keep the original value, including the sign of floating-point zero. |
| `Int` to `Float` | Round to the nearest binary64 value. Break ties toward the even significand. Overflow yields signed infinity, including with `as?`. |
| `Float` to `Int` | Convert a finite whole number exactly. A fraction, infinity or NaN causes a panic with `as` and returns `none` with `as?`. |

Unary minus binds before a cast. Casts apply from left to right and bind
before multiplication and addition. Arithmetic requires operands of the
same numeric type. Write `5.0 / 2.0` or `(5 as Float) / 2.0` for a
fractional result.

```relang
-42.0 as Int * 2
// Result: -84
```

### Exact values and rounding

An integer converted back from `Float` reflects the stored binary64 value.
Keep the original `Int` when adjacent values must remain distinct.

```relang
let original = 9007199254740993;
(original & original as Float as Int)
// Result: (9007199254740993 & 9007199254740992)
```

A `Float` can already be a whole number even when its decimal spelling
is very short. The closest binary64 value to 10³⁰ is slightly larger
than 10³⁰. Converting it to `Int` preserves every digit of that value.

```relang
1e30 as Int
// Result: 1000000000000000019884624838656
```

The [integer magnitude limit](reference-state-format.md) applies to both
forms. For example, with an eight-bit limit, `256.0 as? Int` reports
`ResourceLimit` because 256 needs nine bits. A caller must distinguish
this host diagnostic from a missing result.

### Choosing a supported conversion

The checker rejects unsupported pairs with `RL2022` even with `as?`.
To read an integer from text, use `Int.parse`. The spelling `as!` is invalid.

```relang
"42" as? Int
// Error: RL2022
```

```relang
42 as! Int
// Error: RL1001
```

The checker needs a known numeric type. Give a missing reading a type
such as `Float?` before using `as? Int`. A bare `none` carries no
numeric type. The checker can also trace the fields of list items.

```relang
type Item { quantity: Int }
fn items(): [Item] = [Item(quantity: 3)]
items().any { item -> item.quantity as Float > 2.5 }
// Result: true
```

For a provider reply, declare the numeric result type before converting.
Here the `echo` provider returns the original `Float`. The worker waits
for the reply before it converts the whole number to `Int`.

```relang
fn read(): Float = await request("echo", 42.0, 1, 5s)
read() as Int
// After resume: 42
```

## Decoding JSON records

Use `as` to decode a JSON object into a declared record. The decoder
matches fields by name, ignores extra fields and visits nested records
and lists. A missing or null optional field becomes `none`. Every required
field must be present, even if its constructor has a default.

```relang
type User { id: Int, name: String? }
let user = ({ "id": 7, "extra": 0 }) as User;
let name = user.name ?? "guest";
let id = user.id;
"$id/$name"
// Result: 7/guest
```

With `as?`, an absent source or a mismatched field makes the entire
conversion return `none`. This includes a supplied but invalid optional
field. The implementation treats repeated occurrences of a declared
field as a mismatch. A required `Json` field retains JSON null.

```relang
type Line { count: Int? }
type Order { lines: [Line] }
let data = json("{\"lines\":[{\"count\":1.00000000000000001}]}");
(data as? Order) == none
// Result: true
```

A strict mismatch panics at `as`. For example, the same fractional
count produces `INVALID_RECORD_CAST`. The diagnostic identifies
`$.lines[0].count`, the expected type and the observed JSON kind.
It omits the input value. List indices start at zero.

```relang
type Line { count: Int }
({ "count": false }) as Line
// Error: RL3001
```

Use `String`, `Bool`, `Int`, `Float`, `Json`, nested records, lists
and optional fields. Integer fields require an exact whole number.
Both `1e3` and `1000.0` qualify. Float fields round once to the nearest
binary64 value, with ties to even. Overflow yields signed infinity.
Exact zero becomes positive zero. A nonzero value that rounds to zero
keeps its sign. Numeric resource limits still apply with `as?`.

```relang
type Reading { count: Int, level: Float }
let data = json("{\"count\":1e3,\"level\":1e400}");
let reading = data as Reading;
reading.count == 1000 and reading.level > 1e300
// Result: true
```

The checker rejects nondecodable targets, including a handle nested
inside a list, before evaluating the source.

```relang
type Jobs { pending: [*Int] }
json("{}") as? Jobs
// Error: RL2022
```

## Products and unions

A product holds both components in order. Write `Int & Int` in a type and
`(2 & 2)` in an expression. The two positions remain distinct even when
their values are equal. A type alias gives an existing type another name.
An alias cannot refer to itself, even through other aliases.

```relang
type Pair = Int & Int
fn sum(pair: Pair): Int {
    let (a & b) = pair;
    a + b
}
sum((2 & 2))
// Result: 4
```

The inner parentheses construct one argument. To pass two arguments,
use a comma. A longer product groups from the left, so `(1 & 2 & 3)`
means `((1 & 2) & 3)`. The shape of a binding must match the value.

```relang
let (first & (second & third)) = (1 & (2 & 3));
(first & second & third)
// Result: ((1 & 2) & 3)
```

```relang
let ((first & second) & third) = (1 & (2 & 3));
third
// Error: RL2001
```

A loop can split each element into fresh immutable names.

```relang
var total = 0;
for (price & quantity) in [(7 & 2), (3 & 1)] {
    total = total + price * quantity;
}
total
// Result: 17
```

A union holds one alternative. Type `&` binds more tightly than `|`, so
`String & Int | None` means a pair or absence. Write `String & (Int | None)`
to make only the second component optional. Repeated alternatives collapse
after alias expansion, regardless of order. `Int | Float` keeps both numeric
types distinct.

```relang
type Count = Int
type Reading = Count | Float | Int
let value: Reading = 2.5;
value
// Result: 2.5
```

See [state formats](reference-state-format.md) for a product whose final
component waits for a reply.

## Optional values

The only value of `None` is `none`. The type `Unit` has the distinct value
`unit`. Every module reserves the type name `None`, including for import
aliases. Declaring `type None = Int` produces `RL2020`.

`Int?` means `Int | None`. Repeating optionality in `(Int?)?` still yields
`Int?`, and `None?` reduces to `None`. A handle prefix binds more tightly
than the optional marker. Write `*Int?` for an optional handle and
`*(Int?)` for a handle whose result can be absent.

A required `Int` rejects `none` before execution, including through an alias.

```relang
type Count = Int
let count: Count = none;
count
// Error: RL2001
```

Use `?.` for each field access that can start from an absent value. The
receiver runs once. If it is `none`, that step returns `none`. The compiler
still checks the field name. A field that was already optional stays optional.

Use `??` to supply a default. Only `none` selects the right operand. Values
such as `0`, `false` and an empty string pass through unchanged. The compiler
checks both sides even when it knows which one will run. Write `a ?? b ?? c`
for `a ?? (b ?? c)`. Boolean `or` binds more tightly than `??`.

```relang
type Address { city: String? }
type Person { address: Address? }
fn city(person: Person?, backup: String? = none): String =
    person?.address?.city ?? backup ?? "unknown"
let home = city(Person(Address("Lyon")));
let away = city(Person(), "Paris");
let absent = city(none);
"$home/$away/$absent"
// Result: Lyon/Paris/unknown
```

A fallback can suspend. In this example only the second call needs to wait.
After resumption, evaluation continues inside the selected fallback.

```relang
fn backup(): Int {
    await timer(0ms);
    return 42
}
fn count(value: Int?): Int = value ?? backup()
let first = count(0);
let second = count(none);
(first & second)
// After resume: (0 & 42)
```

Compare an optional with `none` in either order. The present branch can use
the value directly. A write that can make the value absent again ends that
guarantee. Test the new value before using it as a required operand.

```relang
fn increment(n: Int?): Int {
    if none == n { return 0 }
    n + 1
}
(increment(41) & increment(none))
// Result: (42 & 0)
```

You can also handle absence in a separate match arm.

```relang
let count: Int? = none;
match count { none -> 0, _ -> 1 }
// Result: 0
```

This match tests whether a count exists. Use `n: Int -> n + 1` for a present
count, or use [safe arithmetic](#parsing-integers-and-safe-arithmetic)
such as `count +? 1` to preserve absence. If the first step should produce a specific value,
track whether the counter has started with a separate `Bool`.

For example, the first item has index zero. After processing item zero,
the next index is one.

```relang
type Cursor { index: Int, started: Bool }
fn next(cursor: Cursor): Int =
    if cursor.started { cursor.index + 1 } else { 0 };
let fresh = Cursor(index: 0, started: false);
let firstDone = Cursor(index: 0, started: true);
(next(fresh) & next(firstDone))
// Result: (0 & 1)
```

## String interpolation

Use `$name` to insert a variable into a string. Use `${expression}` for a calculation
or to mark where a name ends. For example, `"${n}x"` appends the letter `x` to the
value of `n`, while `"$nx"` looks up a variable named `nx`.

```relang
let n = 2;
"$n = ${1 + 1}"
// Result: 2 = 2
```

Keep quoted strings on one line. Replace physical line breaks with `\n` or `\r\n`.
In earlier builds, `"$x"` produced the literal text `$x`. Escape a dollar with
`\$` to keep that text or to write a price such as `"\$10"`.

```relang
let x = 1;
"\$x = $x"
// Result: $x = 1
```

Each expression runs once, from left to right. If one suspends, execution
continues with the part of the string already built. Braces inside an expression
must balance. To use quoted text inside a calculation, bind it to a variable first.

```relang
let label = "items";
let count = 2;
"$label = ${if count > 0 { count } else { 0 }}"
// Result: items = 2
```

Every unescaped dollar must introduce a name or a complete expression.
The checker reports `RL2014` for a stray dollar, empty braces, an incomplete
expression, extra tokens or a nested escaped quote.

```relang
"${1+}"
// Error: RL2014
```

## Byte literals

Keep a byte literal on one line. Write `\x` followed by exactly two hexadecimal
digits for a byte, `\\` for a backslash and `\"` for a quote. Use `\x0a` for
a line feed. Dollar signs in byte literals are ordinary bytes. Escapes are
decoded once. In this example, the backslash from
`\x5c` and the following three characters remain four separate bytes.

```relang
b"\x41\x5cx42"
// Result: b"\x41\x5c\x78\x34\x32"
```

## Duration literals

Write a whole number followed immediately by `ms` (milliseconds), `s` (seconds),
`m` or `min` (minutes), or `h` (hours). You can put a single underscore between
digits for any unit. The launcher prints the largest whole unit that fits exactly.
For example, `1m` displays as `1min` and represents 60,000 milliseconds.

```relang
let timeout: Duration = 1_0m;
timeout
// Result: 10min
```

The largest whole-minute literal is `153722867280912m`. Adding one minute exceeds
the signed 64-bit millisecond range.

```relang
153722867280913m
// Error: RL2021
```

When upgrading older scripts, check numbers immediately followed by identifiers.
For example, `let m = 7; 1m` now returns a duration instead of reading `m`.
Even `1more` starts with the duration `1m` and leaves the identifier `ore`.
Use a newline or semicolon to keep two statements separate.

```relang
let m = 7;
1
m
// Result: 7
```

## Records and lists

Declare a record with `type` and call its name to construct a value. Read a field
with `.`. Give positional arguments first, then labeled arguments in any order.
Each field accepts one value. Omit a field if it has a default or an optional
type. A declared default takes precedence over `none`. Write `Marker()` for a
fieldless record. Constructors use the same argument rules for variants and signals.

Supplied arguments run once in written order. Omitted defaults then run in
declaration order and can read earlier fields. A suspension in either phase
keeps the values already computed. A field default cannot use `return` or
propagate a failure with `!` out of the constructor. Handle early exits in
a function.

Constructors follow the [same warning rule as functions](#functions-and-arguments).
For fields `x: Int` and `y: Int`, `Point(x, y)` is silent and `Point(y, x)`
warns. Use labels such as `Point(x: 1, y: 2)` for literal values.

Keep braces for declarations and bindings. `Order { id: 42 }` is invalid.
`Order { id }` in expression position supplies a trailing lambda, which a
constructor cannot accept.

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

```relang
type Status = Pending | Paid
type Pending {}
type Paid { id: Int }
let payment: Status = Paid(42);
payment
// Result: Paid { id: 42 }
```

Use `signal` to declare a signal record for the worker.

Extract fields with `let { id, note } = order`. The checker uses the static
type of the value or loop element. Choose distinct fields in any order and
omit the type name before the braces. For an optional or a union, narrow
the value to a single record first. With `var`, reassigning an extracted
local leaves the original record unchanged.

A binding annotation checks the whole value. For example, `let { id }: Order = reply`
checks an untyped host reply against `Order` before reading `id`. A mismatched
record fails that check. For a `Json` source, decode it explicitly with
`let { id } = reply as Order`.

```relang
type Order { id: Int, quantity: Int = 1, note: String? }
let order = Order(id: 42);
let { id, note } = order;
var total = 0;
for { quantity } in [order, Order(43, quantity: 2)] {
    total = total + quantity;
}
"$id/$note/$total"
// Result: 42/none/3
```

### Maps and JSON objects

Use `Map<K, V>` when you need immutable key lookup. Keys are `String` or
`Int`. An annotation, parameter or record field tells the checker to build a
map, including for an empty object. Use `put` to produce an updated map.
The original keeps its entries. A replacement keeps its position.

```relang
let stock: Map<String, Int> = { "tea": 2 };
let updated = stock.put("tea", 3);
let before = stock["tea"] ?? 0;
let after = updated["tea"] ?? 0;
"$before/$after"
// Result: 2/3
```

Both `stock[key]` and `stock?[key]` return an optional value. A missing
key and a stored `none` both yield `none`. The first spelling requires a
present map and key. The second skips the key expression on an absent map.
An empty map still evaluates the key. An absent receiver also skips both
arguments of `?.put`.

```relang
fn key(): Int { await timer(0ms); return 1 }
let unavailable: Map<Int, Int>? = none;
let empty: Map<Int, Int> = {};
let first = unavailable?[key()] ?? 0;
let second = empty?[key()] ?? 7;
first + second
// After resume: 7
```

Literal keys cannot be computed or interpolated. Escape a dollar sign in
a string key as `\$`. Use `put` for computed keys. Map keys must be unique
after decoding, so `1` and `01` conflict.

```relang
let counts: Map<Int, Int> = { 1: 2, 01: 3 };
counts
// Error: RL2001
```

With no map context, a string-key object is `Json`. JSON objects keep
repeated names in source order.

```relang
let response = { "a": 1, "a": 2 };
response
// Result: {"a":1,"a":2}
```

In a match arm,
`{}` is an empty block. Use `({})` for an empty object. A nonempty
object with a quoted key needs no extra parentheses.

```relang
let response = match { true -> { "price": 1.0 / 10.0, "count": 18446744073709551616 }, _ -> ({}) };
response
// Result: {"price":0.1,"count":18446744073709551616}
```

JSON construction preserves exact integers and existing JSON numbers.
A finite Float uses its shortest round-tripping decimal representation.
Both signed zeros become zero. An infinite value or NaN causes a
`NONFINITE_JSON` panic at insertion before any enclosing request is sent.

### List access

Give an empty list an element type, as in `let scores: [Int] = []`.
The other branch of a conditional or the left side of `??` can provide the
element type. For example, when `scores` has type `[Int]?`, `scores ?? []`
produces a list of integers. An empty list by itself has no element type.

```relang
let scores: [Int]? = none;
(scores ?? []).append(7)[0]
// Result: 7
```

To mix unrelated types, give the literal a known union element type.
A declaration can supply it, as can an existing parameter type. For example,
when `rows` already has type `[[Int | String]]`, `rows.append([1, "one"])`
checks its argument against `[Int | String]`. A function result inferred
from the mixed literal itself supplies no such context.

```relang
fn labels(): [Int | String] = [1, "one"]
labels()[0]
// Result: 1
```

```relang
fn labels() = [1, "one"]
labels()
// Error: RL2001
```

Write `[7]` for one element. A trailing comma is invalid.
`append` returns a new list. Positions start at zero and negative positions
count from the end.

```relang
let scores = [10, 20];
let updated = scores.append(30);
scores[-1] + updated[0]
// Result: 30
```

Use `..` to exclude the upper bound or `..=` to include it. Omit the lower
bound to start at zero or the upper bound to take the rest. An exclusive
slice may start and end at the list length, giving an empty list. A supplied
inclusive end must name an element. Reversed bounds after normalization
and out-of-range positions cause a `LIST_BOUNDS` panic on strict access.

```relang
let scores = [10, 20, 30];
scores[1..][-1] + scores[..=1][0]
// Result: 40
```

Write `?[` together on the same line as the receiver to get `none` for an
invalid position or an absent operand. Each step is independent. In
`people[i]?.name` the index is still strict. Use `people?[i]?.name` to make
both steps optional. The checker verifies even a skipped selector.

```relang
let scores: [Int]? = none;
scores?["first"]
// Error: RL2001
```

An absent receiver skips the selectors. A present list evaluates them once
in source order, even when the lower bound is `none`. A panic in a selector
still ends execution. To force eager evaluation, bind the list first, then
the bounds, before using `?[`.

```relang
fn upper(): Int {
    await timer(0ms);
    return 2
}
let low: Int? = none;
let scores = [10, 20];
scores?[low..upper()]?[0] ?? 7
// After resume: 7
```

Lists support `find`, `any` and `all` with a predicate. Use an explicit item name
or the implicit `it`. A direct `await` in the predicate is unsupported.

```relang
let values = [1, 2, 3];
values.any { n -> n > 2 } and values.all { it > 0 }
// Result: true
```

## Operators and control flow

Use `+`, `-`, `*`, `/` and `%` for arithmetic, and `==`, `!=`, `<`, `<=`, `>`
and `>=` for comparisons. Boolean expressions use `not`, `and` and `or`.
Use parentheses to construct a [product](#products-and-unions), for example
`(price & count)`. A bare `price & count` is invalid as a value expression.

### Comparing values

Use the same numeric type on both sides of each comparison. Choose a
conversion explicitly. Near the precision limit of a Float, that choice
can change the result. Ordering binds more tightly than equality.

```relang
let next = 9007199254740993;
let cursor = 9007199254740992.0;
let rounded = (next as Float) > cursor;
let exact = next > (cursor as Int);
let grouped = true == 1 < 2;
"$rounded/$exact/$grouped"
// Result: false/true/true
```

```relang
42 == 42.0
// Error: RL2006
```

Compare data of the same normalized type with `==` or `!=`. Aliases
expand to their underlying types. You can also compare an optional
with `none`. For a union, compare the active alternatives first.
An Int and a Float in the same union are different alternatives.
A record retains its nominal identity inside a union.
Two instances of the same variant compare by their fields. Equality on
failures includes metadata and nested causes. Compare individual fields
when you only need one property.

The current runtime has no element tag on an empty list. The checker
reports `RL2006` for equality on unions whose alternatives can share
the same stored representation, such as `[Int] | [String]`. Use distinct
named record variants to keep the alternatives identifiable. A dynamically
typed reply also needs a typed binding before comparison.

```relang
let x: Int | Float = 42;
let y: Float | Int = 42.0;
x == y
// Result: false
```

Equality checks record fields, product components and list elements
recursively. List order matters. Map insertion order does not. A key
whose value is `none` differs from a missing key. Data containing
operation handles does not support structural equality. A NaN compares
unequal even to itself inside a list.

```relang
let a: Map<String, Int?> = { "x": 1, "y": none };
let b = a.put("x", 1);
let c: Map<String, Int?> = { "x": 1 };
a == b and a != c
// Result: true
```

JSON numbers compare by exact value. Array order matters. Object
names may appear in any order. For repeated names, the implementation
compares their values in occurrence order.

```relang
let one = json("1.0") == json("1e0");
let more = json("1.00000000000000001") != json("1");
one and more
// Result: true
```

### Branches and loops

Use `if` and `else` to select a branch. Loops support `while`, `for`,
`break` and `continue`. A range excludes the upper bound with `..` and includes it with `..=`.

```relang
var total = 0;
for i in 1..=4 {
    total = total + i;
}
total
// Result: 10
```

Put parentheses around a range bound that uses `await`, `catch`, `??`, `and`,
`or`, a comparison or a type test. For example, `for i in 0..(n ?? 2) { i }`
uses two as the upper bound when `n` is absent. The same rule applies to
slice bounds, as in `xs[..(n ?? 2)]`.

A list loop evaluates its input once and visits each position in order.
Each iteration gets a fresh immutable binding. A typed empty list skips the body.
For example, declare `let xs: [Int] = [];` before using `for n in xs { n }`.
A populated row can supply the element type of an empty sibling.
For `[[], []]`, give the outer binding an explicit type such as `[[Int]]`.
The loop below visits both rows, including the empty one.

```relang
let rows = [[1], []];
var count = 0;
for row in rows { count = count + 1 }
count
// Result: 2
```

Use `continue` to skip the rest of the current iteration or `break` to
leave the innermost loop. Both produce `RL2017` outside a loop or
when used inside a `find`, `any` or `all` predicate to reach an outer
loop. This example attempts to break out of the loop from inside `any`.

```relang
for n in [1, 2] {
    [1].any { if it == n { break; true } else { false } }
}
// Error: RL2017
```

Instead, test the result in the loop body with
`if [1].any { it == n } { break }`.

```relang
var sum = 0;
for n in [2, 0, 2, -1, 5] {
    if n == 0 { continue }
    if n < 0 { break }
    sum = sum + n;
}
sum
// Result: 4
```

### Matching values

A `match` evaluates its subject once and takes the first matching arm.
Use literals, `none`, type tests or bindings. A final `_` accepts anything
left over. A bare name binds any value, even if the name also denotes a type.
Use `is Approved` to test a variant. A bare `Approved` hides every following
arm and triggers warning `RL2029`. The same warning applies when a product
of bindings and wildcards accepts every possible subject. An empty arm body `{}` yields `unit`.

The compiler reports `RL2028` if an alternative is missing. Cover every
alternative, including any added later. A union arm covers all its
remaining alternatives. Count absence separately for an optional value and
include `Failure` when matching a fallible value such as `!Decision`.

```relang
let count = 2;
match count { 1 -> "single", _ -> "multiple" }
// Result: multiple
```

Group a type test before another test or comparison, as in `(value is Int) == true`.
The compiler rejects tests that would need to distinguish `[Int]` from `[String]`
in a union by inspecting an empty list. The same restriction applies to pending
handles such as `*Int | *String`. Testing a narrower payload, for example
`xs is [Int]` for `xs: [Int | String]`, also fails with `RL2015`. Use distinct named records to tell the cases apart.

Use `is` and `is not` to test a value. In a match on a named subject,
`is Declined` makes its fields available inside that arm.

```relang
type Decision = Approved | Declined
type Approved {}
type Declined { reason: String }
let reply: Decision = Declined("late");
let denied = reply is not Approved;
let message = match reply {
    is Declined -> reply.reason,
    is Approved -> "ok"
};
"$denied/$message"
// Result: true/late
```

For a computed subject, bind the whole record as `d: Declined`. Extract
fields with a separate `let` in the arm body. Field destructuring directly
in a pattern is invalid. The following program waits to get the decision,
then waits again with the selected record and its field still in scope.

```relang
type Decision = Approved | Declined
type Approved {}
type Declined { reason: String }
fn decide(): Decision {
    await timer(0ms);
    return Declined("late")
}
match decide() {
    is Approved -> "ok",
    d: Declined -> {
        let { reason } = d;
        await timer(0ms);
        "$reason/${d.reason}"
    }
}
// After 2 resumes: late/late
```

Product patterns preserve order and grouping. A binding is local to its arm.

```relang
let item = (7 & ("apples" & true));
match item {
    (n: Int & (name: String & true)) -> "$n $name",
    _ -> "unavailable"
}
// Result: 7 apples
```

For computed conditions, omit the subject and finish with `_`. Conditions
run in order until one is true. To compare several expressions with a single
expensive result, save that result in a local first.

```relang
let count = 2;
match { count == 0 -> "empty", count == 1 -> "single", _ -> "many" }
// Result: many
```

## Awaitables and failures

- `handle.value()` returns the available success value or `none` without waiting. Use `handle.failure()` to inspect a failure.
- `await handle` reads the outcome and can suspend. See [awaitables](tutorial-awaitables.md).
- With awaitables, `and` joins and `or` races. See [coordination](tutorial-coordination.md).
- `(await handle)!` propagates a failure. See [failure handling](tutorial-failures.md).
- In a worker, `timer(5s)`, `request("quote", 21, 1, 5s)` and `receive<Approval>()`
  require the host to advance time or deliver an event. A timeout can race a task
  with a timer. The core has no `retry` statement.
- The worker saves a checkpoint when an awaited result is unavailable. See [checkpoint recovery](howto-suspend-resume.md).
- `dispatch` belongs to the [step compiler](reference-native-builds.md).

### Choose a fallback with `catch`

`!T` means `T | Failure`. The placement of `!` determines what can fail.
For `![Int]` the whole result can be a failure. For `[!Int]` each item
may be a failure and the list itself is a success.

`value catch backup` evaluates `value` once. Only a top-level failure runs
`backup`. The result type includes the successful alternatives of `value`
and every possible result of `backup`. A panic terminates execution even
inside `catch`. The keyword `catch` is reserved. You can still use
`default` as a variable name.

`!Int?` admits an integer, `none` or a failure. A successful `none` skips
the fallback. Use `??` to replace absence separately.

```relang
fn amount(): !Int? = none;
let default = 5;
(amount() catch default) ?? 42
// Result: 42
```

A plain integer has no failure alternative.

```relang
42 catch 0
// Error: RL2006
```

Successive fallbacks group from the left. `a catch b catch c` means
`(a catch b) catch c`. The third expression runs only if both earlier
expressions fail.

`await a or b catch backup` means `(await (a or b)) catch backup`.
To use the result of a wait as an operand, group it explicitly, as in
`1 + (await price catch 0)`. Postfix `!` binds before `await`, so use
`(await price)!` to propagate a failed wait.

### Inspect a failure or unwrap an optional

Only the runtime constructs failures. Match the variant to read its fields.
All variants carry `meta.id`, `meta.sourceId`, `meta.execution` and `meta.failedAt`.
An inline return preserves the identity. Returning a failure from the root closes
the execution as Failed. Returning a list of failures completes with that list.

A postfix bang on a plain optional extracts the present value. If the optional
is absent, the execution panics with `ABSENT_OPTIONAL` at the bang.

```relang
let count: Int? = 7;
count!
// Result: 7
```

A bare `none` has no success type to extract.

```relang
none!
// Error: RL2006
```

### Choosing a timer argument

The checker selects `timer(Duration)` or `timer(Timestamp)` before execution.
An untyped reply can produce `RL2024` even with the argument label `d:`.
Bind a delay to a `Duration` or an absolute deadline to a `Timestamp` first.
If two branches produce different timer argument types, call `timer` inside
each branch so each call has one argument type.

```relang
let delay: Duration = await request("echo", 1ms, 1, 5s);
await timer(delay);
1
// After 2 resumes: 1
```
