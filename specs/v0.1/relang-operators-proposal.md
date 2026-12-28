# ReLang Operators

*Complete Operator Reference*

---

## 1. Overview

Each category of operators has a distinct purpose.

| Category | Purpose |
|----------|---------|
| Arithmetic | Numeric computation |
| Comparison | Value comparison |
| Logical | Boolean logic |
| Coordination | Awaitable composition |
| Data | Type construction |
| Access | Member and index access |
| Type | Type conversion and testing |
| Null-safety | Optional handling |
| Failure handling | Local recovery or early return |
| Range | Sequence generation |

### 1.1 Evaluation order

After grouping expressions by [precedence](#11-precedence-table), evaluate operands from left to right. Evaluate a receiver before its arguments and supplied arguments in source order, even when named arguments appear in a different order from their parameters. Tuple components, list elements, object values and supplied record fields also follow source order. Evaluate omitted argument and field defaults afterwards in declaration order. An early return through `catch return` or a panic prevents evaluation of later operands.

Evaluate only the selected branch of an `if` or `match`. Boolean `and` and `or` short-circuit. The right operand of `??` runs only on absence. A `catch` fallback runs only on failure. [Safe arithmetic](#23-safe-arithmetic) and casts evaluate all operands. Optional navigation skips the arguments, index, key or bounds of a step whose receiver is `none`. Awaitable `and` and `or` evaluate **both** operands, even if the first handle has already resolved.

```relang statements
let approvals = receive<Approval>() and receive<Approval>()
let (first & second) = await approvals catch return
```

The wait registers both receives in operand order. With approvals A and B buffered in that order, the first delivery resolves the left handle with A. A restart after that commit restores both handles. The next delivery resolves the right one with B. See [signal delivery](relang-signals-proposal.md#3-delivery-order-and-recovery).

---

## 2. Arithmetic Operators

### 2.1 Binary Operators

Use two values of the same numeric type. The result has that type. A mixed pair such as `7 / 2.0` is a compile error. Convert an operand before the operation to change its type. For example, `(7 as Float) / 2.0` yields `3.5`, while `(7 / 2) as Float` yields `3.0`.

| Operator | Description | Types | Example |
|----------|-------------|-------|---------|
| `+` | Addition | `Int`, `Float` | `3 + 2` → `5`, `1.0 + 2.0` → `3.0` |
| `-` | Subtraction | `Int`, `Float` | `5 - 2` → `3`, `5.0 - 2.0` → `3.0` |
| `*` | Multiplication | `Int`, `Float` | `3 * 4` → `12`, `2.0 * 3.0` → `6.0` |
| `/` | Division | `Int` (truncated), `Float` | `7 / 2` → `3`, `7.0 / 2.0` → `3.5` |
| `%` | Remainder | `Int` only | `7 % 3` → `1` |

### 2.2 Unary Operators

| Operator | Description | Example |
|----------|-------------|---------|
| `-` | Negation | `-5` |

#### Integer boundaries

Integer operations produce exact arbitrary-precision integers. Division truncates toward zero. A nonzero remainder has the dividend's sign.

Integer division or remainder by zero [panics](relang-spec-v0.1-canonique.md#36-panic) and terminates the execution. If a panicked child resolves a pending spawn handle, the parent observes `FunctionPanicked`.

Here `lo` is −2⁶³ and `hi` is 2⁶³ − 1. Assume sufficient [resources](relang-spec-v0.1-canonique.md#integer-resource-limits) for each independent evaluation.

| Expression | Result |
|---|---|
| `-7 / 3` | `-2` |
| `-7 % 3` | `-1` |
| `7 % -3` | `1` |
| `lo % -1` | `0` |
| `lo / -1` or `-lo` | `9223372036854775808` |
| `hi + 1` or `hi +? 1` | `9223372036854775808` |
| `lo - 1` | `-9223372036854775809` |
| `hi * 2` | `18446744073709551614` |
| `1 / 0` or `1 % 0` | Panic |

```relang program
fn divide(d: Int): Int = 1 / d

fn inspectDivision(): Int | Failure {
    await spawn divide(0)
}
```

The child panics before returning an integer. The await expression in `inspectDivision` yields `FunctionPanicked`. Calling `divide(0)` inline would panic the caller instead. For `Float` operations, use [IEEE 754 arithmetic](relang-primitives-proposal.md#22-float).

### 2.3 Safe Arithmetic

Each arithmetic operator has a safe form that returns an optional. This table covers numeric operands. For time operands see [duration arithmetic](#25-duration-arithmetic) and [timestamp arithmetic](#26-timestamp-arithmetic).

| Operator | Yields `none` when |
|---|---|
| `+?` `-?` `*?` and unary `-?` | An operand is absent |
| `/?` | An operand is absent or the integer divisor is zero |
| `%?` | An operand is absent or the divisor is zero |

```relang statements
let total = price *? quantity
let ratio = amount /? count
let delta = -? balance
let fallback = total ?? 0
```

For numeric operations each operand may have type `T` or `T?` for the same numeric `T`. The result is `T?`. For `%?`, `T` must be `Int`. With `n: Int?`, `n +? 1` is valid and `n +? 1.0` is a compile error even when `n` holds `none`. To obtain a `Float?`, write `(n as? Float) +? 1.0`.

Evaluate each operand once from left to right, even if an earlier one is absent. In `amount /? readCount()`, `readCount()` runs when `amount` is `none`. The marker covers only that operator, so a panic inside `readCount()` still terminates the execution. Floating-point operands follow IEEE 754, so `1.0 /? 0.0` is positive infinity.

### 2.4 String Concatenation

| Operator | Description | Example |
|----------|-------------|---------|
| `+` | Concatenation | `"a" + "b"` → `"ab"` |

### 2.5 Duration Arithmetic

Let `d` be a duration and `n` an arbitrary-precision integer. All rows return a duration. Check the exact result against the [millisecond bounds](relang-primitives-proposal.md#4-time-primitives). Division discards fractional milliseconds toward zero.

| Operator | Description | Example |
|----------|-------------|---------|
| `-d` | Negate | `-1s` → `-1000ms` |
| `+` | Add durations | `1h + 30m` → `90m` |
| `-` | Subtract durations | `1h - 15m` → `45m` |
| `d * n` | Scale duration | `5s * 3` → `15s` |
| `d / n` | Divide duration | `1m / 2` → `30s` |

### 2.6 Timestamp Arithmetic

| Operator | Description | Result |
|----------|-------------|--------|
| `t + d` | Add duration to timestamp | `Timestamp` |
| `t - d` | Subtract duration from timestamp | `Timestamp` |
| `t1 - t2` | Difference between timestamps | `Duration` |

For both tables, strict overflow and division by zero panic. Marking the operator with `?` yields `none` for these cases or absent operands, following §2.3 evaluation order. The result is optional even on success. For example, `t +? d` returns `Timestamp?` and `t1 -? t2` returns `Duration?`.

Let `minD` and `maxD` denote the duration endpoints and `first` and `last` the timestamp endpoints. Assume sufficient execution resources.

| Strict expression | Result | Safe expression | Result |
|---|---|---|---|
| `maxD + 1ms` | Panic | `maxD +? 1ms` | `none` |
| `-minD` | Panic | `-?minD` | `none` |
| `minD / -1` | Panic | `minD /? -1` | `none` |
| `1ms / 0` | Panic | `1ms /? 0` | `none` |
| `last + 1ms` | Panic | `last +? 1ms` | `none` |
| `first - 1ms` | Panic | `first -? 1ms` | `none` |
| `last - first` | Panic | `last -? first` | `none` |

With `n = 18446744073709551616`, `0ms * n` and `1ms / n` yield zero milliseconds. `1ms * n` panics and `1ms *? n` yields `none`.

---

## 3. Comparison Operators

| Operator | Description | Example |
|----------|-------------|---------|
| `==` | Equal | `a == b` |
| `!=` | Not equal | `a != b` |
| `<` | Less than | `a < b` |
| `<=` | Less than or equal | `a <= b` |
| `>` | Greater than | `a > b` |
| `>=` | Greater than or equal | `a >= b` |

All six numeric comparisons require operands of the same numeric type. Reject `42 == 42.0` and `42.0 < 43` at compile time. Use `42.0 < 43.0` or `42 < 43`. Comparing `Int` with `String` is also a compile error. [Equality](relang-equality-proposal.md) describes comparisons inside the same union or sealed type. On handles, `==` and `!=` compare [logical identity](relang-equality-proposal.md#11-awaitable-equality).

---

## 4. Logical Operators

### 4.1 Boolean Operators

| Operator | Description | Short-circuit |
|----------|-------------|---------------|
| `and` | Logical AND | Yes — `b` not evaluated if `a` is false |
| `or` | Logical OR | Yes — `b` not evaluated if `a` is true |
| `not` | Logical NOT | N/A |

```relang statements
let result = isValid and isActive
let fallback = primary or secondary
let inverted = not enabled
```

### 4.2 Type-Based Disambiguation

The behavior of `and` and `or` depends on operand types.

| Operands | Interpretation | Result |
|----------|----------------|--------|
| `Bool and Bool` | Logical AND | `Bool` |
| `Bool or Bool` | Logical OR | `Bool` |
| `*A and *B` | Coordination (all) | `*(A & B)` |
| `*A or *B` | Coordination (race) | `*(A \| B)` |

A Boolean and a handle cannot be combined. Handles may have different success types. Parsing uses the same precedence in both modes. Type checking then selects Boolean logic or coordination.

---

## 5. Coordination Operators

For awaitable types only. The table shows result-only annotations. For `*A` and `*B` operands, inference gives `Awaitable<A & B, *A & *B>` for a join and `Awaitable<A | B, *A | *B>` for a race.

| Operator | Description | Result Type |
|----------|-------------|-------------|
| `and` | All must succeed, otherwise `AndFailed` | `*(A & B)` |
| `or` | First success wins (fail-last) | `*(A \| B)` |

```relang statements
let both: *(User & Orders) = getUser() and getOrders()
let any: *(Primary | Fallback) = tryPrimary() or tryFallback()
```

The first success wins a race. If every branch fails, the result of `await` is `OrFailed`. A timer winning the race is a successful `Timestamp`, distinct from aggregate failure. [Union normalization](relang-types-proposal.md#42-union-normalization) keeps just one copy of each alternative. For two `*T` operands, `or` returns `*T` with no branch tag. Neither operator cancels the operands it leaves pending. `wait race` returns the direct winning operand or the same `OrFailed` as `await race`. To compose a threshold with either operator, use [`earliest(k)`](relang-awaitables-proposal.md#34-selecting-from-a-list).

---

## 6. Data Operators

### 6.1 Product Type (`&`)

Parenthesized expressions separated by `&` form a tuple. The same separator joins product types.

```relang statements
let pair: Int & String = (42 & "hello")
let triple: Int & String & Bool = (1 & "a" & true)
```

See [tuples](relang-tuples-proposal.md) for grouping and destructuring.

### 6.2 Sum Type (`|`)

Use `|` to declare alternatives in a type.

```relang statements
let value: Int | String = 42
let result: Success | Failure = getResult()
```

A value inhabits one alternative. The token `|` is available in types only.

---

## 7. Access Operators

### 7.1 Member Access (`.`)

```relang statements
user.name
user.address.city
list.length()
```

### 7.2 Index Access (`[]`)

```relang statements
list[0]             // first element
list[-1]            // last element
list[100]           // panics if out of bounds
map["key"]          // V? for Map<String, V>, none if missing
```

### 7.3 Optional indexing and slicing (`?[]`)

Use `?[` to navigate a list or map. Only lists support slices.

```relang statements
list?[0]            // first element or none
list?[100]          // none if out of bounds
list?[1..10]        // none if the slice is out of bounds
```

Each step has its own marker. `items[i]?.name` can panic on a bad index. `items?[i]?.name` yields `none` in that case. For a present receiver, evaluate all supplied bounds in order even when the first is absent. A panic in a selector still terminates execution. See [collection navigation](relang-spec-v0.1-canonique.md#43-collections).

### 7.4 Calls (`()`)

```relang statements
str.toUpperCase()
list.map { x -> x * 2 }
process(user)
```

Dotted calls refer to built-in operations or qualified names. User functions are declared at module scope.

---

## 8. Type Operators

### 8.1 Type Conversion (`as`)

The compiler chooses a conversion from the static source and target types. The expected result type and the particular input value never change that choice.

| Source and target | Classification | Result of `x as T` |
|---|---|---|
| Same normalized type | Identity | `T` |
| `Int` to `Float` | Total, possibly rounded | `Float` |
| `Float` to `Int` | Checked | `Int`, or panic |
| `Json` to a supported record | Checked | `T`, or panic |
| Any other pair | Unsupported | Compile error |

Convert an `Int` to the nearest binary64 value, ties to even, with signed infinity on overflow. A `Float` converts to `Int` exactly when finite and integral. Convert the stored binary value directly, even beyond 64 bits.

To decode a record, use a JSON object with fields compatible with the declaration. Match keys by field name and ignore extra keys. Decode strings, Booleans and numbers into the corresponding `String`, `Bool`, `Int` or `Float` fields, requiring the exact JSON number to be integral for `Int` (both `1e3` and `1000.0` qualify, while `1.00000000000000001` fails). For a `Float` field, round the exact JSON number once to nearest binary64, ties to even. Exact zero becomes positive zero. Preserve the sign of a nonzero number on underflow to zero. Overflow yields signed infinity, so `1e400` succeeds as positive infinity even under `as?`. Preserve `Json` fields as JSON values. Apply the same rules recursively to nested records and lists. An omitted or null optional field becomes `none`. A missing required field or a mismatched value fails the conversion. A target that cannot be decoded by these rules, such as a record containing a handle, is rejected at compile time.

For a checked conversion, `as` returns `T` and panics on bad input. `as?` returns `T?`, with `none` on bad input, and accepts an optional operand. It does not report why the value was rejected. An unsupported pair is a compile error with either form.

A strict cast's panic diagnostic reports the field path, expected type and observed kind when known, for example `profile.address.zip expected String, found Int`. Omit the input payload. If a caller needs validation details as data, return them explicitly from an application decoder.

```relang statements
let f: Float = 42 as Float
let count: Int = 3.0 as Int            // 3
// let bad = 3.5 as Int                // Panics
let missing: Int? = 3.5 as? Int        // none
// let invalid = true as Int           // Compile error
```

```relang program
type User { id: String, email: String? }

fn decode(data: Json): User? {
    data as? User
}
```

For `{ "id": "u1" }`, `decode` produces a `User` with `email = none`. For `{ "id": 7 }`, it returns `none`. Writing `data as User` instead asserts that the input is valid and panics otherwise. To parse decimal text, use `Int.parse(s)`, which returns `Int?`.

### 8.2 Type Test (`is`)

Tests whether a value is of a specific type. Enables flow-sensitive type narrowing.

| Syntax | Result | Purpose |
|--------|--------|---------|
| `x is T` | `Bool` | Type test |
| `x is not T` | `Bool` | Negated type test |

#### Basic Usage

```relang statements
let value: Int | String = getData()

if (value is Int) {
    // value: Int in this branch
    print(value + 1)
} else {
    // value: String in this branch
    print(value.length())
}
```

#### Flow-Sensitive Narrowing

After an `is` check, the type is narrowed in the appropriate scope.

```relang statements
let r: Data | Failure = await task

if (r is Failure) {
    print("Failure ${r.meta.id}")  // r: Failure
    return
}
// r: Data here (Failure eliminated)
print("Got: ${r}")
```

#### Negation

```relang statements
if (r is not Failure) {
    // r: Data
    use(r)
}
```

#### With Complex Unions

```relang statements
let role: User | Admin | Guest = getRole()

if (role is Admin) {
    useAdminPowers(role)  // role: Admin
} else {
    // role: User | Guest
}
```

### 8.3 Type Test (in patterns)

```relang statements
match value {
    i: Int -> "integer"
    s: String -> "string"
    _ -> "other"
}
```

---

## 9. Null-Safety Operators

### 9.1 Safe Navigation (`?.`)

```relang statements
user?.address?.city     // none if any step is none
```

### 9.2 Null Coalescing (`??`)

```relang statements
name ?? "Anonymous"     // default if none
```

### 9.3 Force Unwrap (`!`)

```relang statements
value!                  // panics if none
user.name!.length()
```

In an expression, postfix `!` binds to its immediate operand. Its normalized type must contain `None` and at least one other alternative. The result retains every alternative except `None`. It never propagates a failure. In `await task!`, it unwraps an optional handle before waiting. The compiler rejects that expression when `task` is a plain `*T`.

### 9.4 Failure handling

`catch` tests for a top-level `Failure`. It leaves every success unchanged.
Choose an ordinary expression for a lazy fallback, a handler to inspect the failure,
or `catch return` to propagate it to the caller. Success skips the entire fallback.

```relang statements
let profile = await fetchProfile(id) catch default
let discount = await fetchDiscount(id) catch 0
let preferences = await fetchPreferences(id) catch none
let page = await fetchPage(id)
    catch await fetchBackup(id)
    catch { f -> cachedPage(id, f) }
```

Here `default` is an existing binding. A successful `none` passes through
`catch` and can be handled separately with `??`.

```relang statements
let response = await http.get(url) catch return
let pair = await (t1 and t2) catch return
let order = loadOrder(url) catch return
let nickname = (await fetchNickname(id) catch return)!
```

The last line propagates a failure, then panics if the successful result is `none`. Reject `catch return` when the operand cannot fail or the function's return type excludes `Failure`. When the static type is `T? | Failure`, `catch return` leaves `T?`. See [propagation](relang-failures-proposal.md#42-handling-failures) and [null safety](relang-null-safety-proposal.md#37-optional-results-of-an-await).

---

## 10. Range Operators

### 10.1 Exclusive Range (`..`)

```relang statements
0..5        // 0, 1, 2, 3, 4
```

### 10.2 Inclusive Range (`..=`)

```relang statements
0..=5       // 0, 1, 2, 3, 4, 5
```

### 10.3 In Slicing

```relang statements
list[1..3]      // elements at index 1, 2
list[1..=3]     // elements at index 1, 2, 3
list[2..]       // from index 2 to end
list[..3]       // from start to index 2
```

---

## 11. Precedence Table

The expression grammar uses the following order, highest first. A token has the same precedence for every operand type.

| Level | Operators | Grouping | Purpose |
|-------|-----------|----------|---------|
| 1 | `.` `?.` `[]` `?[]` `()` | Left to right | Access and calls |
| 2 | `!` | Postfix | Force unwrap |
| 3 | `-` `-?` (unary) `not` | Right | Unary |
| 4 | `as` `as?` | Left | Type conversion |
| 5 | `*` `/` `%` `*?` `/?` `%?` | Left | Multiplicative |
| 6 | `+` `-` `+?` `-?` | Left | Additive |
| 7 | `..` `..=` | Non-associative | Range |
| 8 | `<` `<=` `>` `>=` | Left | Relational |
| 9 | `==` `!=` | Left | Equality |
| 10 | `is` `is not` | Non-associative | Type test |
| 11 | `and` | Chain | Boolean conjunction or coordination |
| 12 | `or` | Chain | Boolean disjunction or race |
| 13 | `??` | Right | Default value |
| 14 | `wait`, `await` | Right | Select direct handles or collect outcomes |
| 15 | `catch` | Left | Recover locally or propagate with `catch return` |

Grouping never depends on operand types. Evaluate a Boolean chain left to right with short-circuiting. For handles, a chain of the same operator forms one composite. Parenthesized subcompositions and bound intermediates keep their own identities and failure trees. Postfix steps chain in source order before `wait` and `await`. See the grouping and line rules in [ADR 12.2](design-decisions.md#adr-122--parse-the-new-operators-without-type-directed-regrouping).

In types, apply `*` and `!` from right to left before `?`, then `&` and `|`. `!A & B` means `(!A) & B`. Write `!(A & B)` to make the entire product fallible. In expressions, `&` separates components of a parenthesized tuple.

### 11.1 Precedence Examples

```text
a + b * c           // a + (b * c)
a < b and c < d     // (a < b) and (c < d)
a ?? b ?? c         // a ?? (b ?? c)
a and b or c        // (a and b) or c for both Bool and handles
a?.b + c            // (a?.b) + c, grouping only, check optionality separately
x as Float + 1.0    // (x as Float) + 1.0 for x: Int
user?.name ?? "?"   // (user?.name) ?? "?"
wait a or b catch return   // (wait (a or b)) catch return
await wait race            // await (wait race)
await t1 or t2      // await (t1 or t2)
await a or b catch return  // (await (a or b)) catch return
await a catch await b catch c  // ((await a) catch (await b)) catch c
a ?? b and c        // a ?? (b and c)
await task!         // await (task!), for an optional handle
(await task catch return)!  // propagate a failure, then unwrap an optional
a +? b *? c         // a +? (b *? c)
xs?[i]?.name        // (xs?[i])?.name, two optional steps
xs[i]?.name         // (xs[i])?.name, a strict index
```

---

## 12. Operator Overloading

ReLang does **not** support user-defined operator overloading.

Use named functions for custom operations. This keeps operator resolution predictable for the compiler and editor tooling.

```relang program
// Instead of overloading +
fn addMoney(a: Money, b: Money): Money {
    Money(cents: a.cents + b.cents)
}
```

---

## 13. Summary by Category

### Arithmetic
`+` `-` `*` `/` `%` (unary `-`)
`+?` `-?` `*?` `/?` `%?` (unary `-?`)

### Comparison
`==` `!=` `<` `<=` `>` `>=`

### Logical (Bool)
`and` `or` `not`

### Coordination (Awaitable)
`and` `or`
`==` `!=` (identity)

### Data Construction
`&` (product) `|` (sum, in types)

### Access
`.` `[]` `?[]` `()`

### Type
`as` `as?` `is` `is not`

### Null-Safety
`?.` `??` `!`

### Failure handling
`catch fallback` · `catch { f -> ... }` · `catch return`

### Range
`..` `..=`

---

*End of proposal*
