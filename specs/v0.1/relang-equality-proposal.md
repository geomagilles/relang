# ReLang Equality Semantics

*How values are compared*

---

## 1. Overview

ReLang uses structural equality for data and logical identity for handles. Operand types determine whether comparison is allowed. A comparison of comparable records, lists, maps or tuples examines their contents recursively.

Two operands of the same normalized static type may be compared if that type supports equality. Direct comparison of `Int` and `Float` is a compile error. A type that admits absence allows comparison with a value of type `None`. For alternatives of a union or sealed group, use their shared type to compare by variant and payload. Handles can be compared directly across result types (§11). Other unrelated types cause a compile error.

---

## 2. Equality Operators

| Operator | Meaning |
|----------|---------|
| `==` | Equal |
| `!=` | Not equal |

There is no reference equality operator. Data compares structurally and [handles](#11-awaitable-equality) by the operation they name.

---

## 3. Primitive Equality

### 3.1 Same-Type Comparison

Primitives of the same type compare by value.

```relang statements
// Int
42 == 42            // true
42 == 43            // false

// Float
3.14 == 3.14        // true
3.14 == 3.15        // false

// Bool
true == true        // true
true == false       // false

// String
"hello" == "hello"  // true
"hello" == "Hello"  // false (case-sensitive)
"" == ""            // true

// Duration
5s == 5s            // true
5s == 5000ms        // true (same duration)
1h == 60m           // true

// Timestamp
t1 == t1            // true
t1 == t2            // depends on time values

// Bytes
b"\x00\x01" == b"\x00\x01"  // true
```

### 3.2 Cross-Type Comparison

All six numeric comparisons require matching numeric types. This check also applies to literals. The compiler cannot insert a conversion even when the value fits exactly. Choose which representation to compare [explicitly](relang-operators-proposal.md#81-type-conversion-as).

```relang statements
// 42 == 42.0       // Compile error. Int and Float.
// 42.0 != 42       // Compile error. Float and Int.
(42 as Float) == 42.0    // true
42 != (42.0 as Int)      // false
// 42 == "42"       // Compile error. Int and String.
// 1 == true        // Compile error. Int and Bool.
// "true" == true   // Compile error. String and Bool.
```

Convert text explicitly and handle invalid input before comparing.

```relang statements
let equal = match Int.parse("42") {
    n: Int -> n == 42
    none -> false
}
```

### 3.3 Float Special Cases

```relang statements
// NaN is not equal to anything, including itself
Float.nan == Float.nan      // false

// Use isNan() to check
Float.nan.isNan()           // true

// Positive and negative zero
0.0 == -0.0                 // true

// Infinity
Float.infinity == Float.infinity        // true
Float.negInfinity == Float.negInfinity  // true
Float.infinity == Float.negInfinity     // false
```

---

## 4. `none` and `Unit` equality

A value of type `None` may be compared with any value whose type admits absence. The sole `Unit` value is `unit`.

```relang statements
let absent: None = none
let empty: String? = none
let present: String? = ""
let outcome: !String? = none
outcome == none     // true
absent == outcome   // true
empty == absent     // true
empty == none       // true
present == none     // false
none == none        // true
unit == unit        // true
// none == 0        // Compile error. Int cannot be absent.
```

---

## 5. Collection equality

### 5.1 Lists

Lists of the same static type compare by length and by corresponding elements in order.

```relang statements
let equal = [1, 2, 3] == [1, 2, 3]           // true
let shorter = [1, 2, 3] == [1, 2]            // false (different length)
let reordered = [1, 2, 3] == [1, 3, 2]       // false (different order)
let changed = [1, 2, 3] == [1, 2, 4]         // false (different element)
let empty: [Int] = []
empty == empty                               // true
let nested = [[1, 2], [3]] == [[1, 2], [3]]  // true
// [1, 2] == ["1", "2"]     // Compile error. Different element types.
```

Comparing `[1, 2]` with `[1.0, 2.0]` is a compile error. Convert the elements explicitly when changing a list's numeric type.

### 5.2 Maps

[Maps](relang-collections-proposal.md#9-maps) of the same static type compare by key set and corresponding values. A key mapped to `none` differs from a missing key, even though both lookups return `none`.

```relang statements
let first: Map<String, Int> = { "a": 1, "b": 2 }
let second: Map<String, Int> = { "b": 2, "a": 1 }
first == second                // true
first == second.put("a", 0)    // false

let absent: Map<String, Int?> = {}
let stored: Map<String, Int?> = { "a": none }
absent == stored               // false
```

---

## 6. Json Equality

Compare JSON numbers by exact mathematical value at every nesting depth. Thus `1`, `1.0` and `1e0` are equal, as are `-0` and `0`. The number `1.00000000000000001` differs from `1` even though both round to the same binary64 value. These rules apply before and after recovery.

JSON arrays preserve order. JSON objects compare by keys and values independent of key order.

```relang statements
let left: Json = { "a": 1, "b": 2 }
let right: Json = { "b": 2, "a": 1 }
let subset: Json = { "a": 1 }
left == right       // true
left == subset      // false

let array: Json = [1, 2]
let swapped: Json = [2, 1]
array == swapped    // false
```

A `Json` variable and a variable of an unrelated static type cannot be compared directly. Decode a supported record first using the [conversion rules](relang-operators-proposal.md#81-type-conversion-as).

---

## 7. User-Defined Type Equality

Two records of the same comparable type are equal when all fields are equal.

```relang
type Point { x: Int, y: Int }

let p1 = Point(x: 1, y: 2)
let p2 = Point(x: 1, y: 2)
let p3 = Point(x: 1, y: 3)

p1 == p2    // true (same field values)
p1 == p3    // false (y differs)
```

### 7.1 Nested Types

Equality is recursive.

```relang
type Rectangle { topLeft: Point, bottomRight: Point }

let r1 = Rectangle(
    topLeft: Point(x: 0, y: 0),
    bottomRight: Point(x: 10, y: 10)
)
let r2 = Rectangle(
    topLeft: Point(x: 0, y: 0),
    bottomRight: Point(x: 10, y: 10)
)

r1 == r2    // true (all nested fields equal)
```

### 7.2 Distinct Nominal Types

The compiler rejects comparison of unrelated record types even when they have identical fields.

```relang
type Point2D { x: Int, y: Int }
type Coordinate { x: Int, y: Int }

let p = Point2D(x: 1, y: 2)
let c = Coordinate(x: 1, y: 2)

p == c      // ✗ Compile error: cannot compare Point2D and Coordinate
```

### 7.3 Optional Fields

```relang
type User { name: String, email: String? }

let u1 = User(name: "Alice", email: "alice@example.com")
let u2 = User(name: "Alice", email: "alice@example.com")
let u3 = User(name: "Alice", email: none)
let u4 = User(name: "Alice", email: none)

u1 == u2    // true
u3 == u4    // true
u1 == u3    // false (email differs)
```

---

## 8. Sealed Type Equality

Sealed types compare by variant and content.

```relang
sealed type Shape = Circle | Square

type Circle : Shape { radius: Int }
type Square : Shape { side: Int }

let c1: Shape = Circle(radius: 5)
let c2: Shape = Circle(radius: 5)
let c3: Shape = Circle(radius: 10)
let s1: Shape = Square(side: 5)

c1 == c2    // true (same variant, same content)
c1 == c3    // false (same variant, different content)
c1 == s1    // false (different variants)
```

Each binding above has the static type `Shape`. If two variables instead have the distinct static types `Circle` and `Square`, introduce bindings with their shared parent type before comparing them.

---

## 9. Product Type Equality

Product types (`A & B`) compare component by component.

```relang statements
let p1: Int & String = (42 & "hello")
let p2: Int & String = (42 & "hello")
let p3: Int & String = (42 & "world")

p1 == p2    // true
p1 == p3    // false
```

---

## 10. Sum Type Equality

Sum types (`A | B`) compare by variant and value.

```relang statements
let v1: Int | String = 42
let v2: Int | String = 42
let v3: Int | String = "42"

v1 == v2    // true (same variant, same value)
v1 == v3    // false (different variants)

let integer: Int | Float = 42
let decimal: Float | Int = 42.0
integer == decimal   // false (distinct union alternatives)
```

---

## 11. Awaitable Equality

Two handles are equal when they name the same logical operation. Their results play no part. Aliases, collection extraction, selection and recovery preserve identity.

```relang statements
let t1: *User = db.getUser("123")
let t2: *User = db.getUser("123")
let alias = t1

t1 == alias                      // true, also after recovery
t1 == t2                         // false, two separate operations
(t1 or t2) == (t1 or t2)         // false, two separate compositions
```

Direct comparison accepts handles with different success types. A precise handle, its `*T` alias and its widened alias still compare equal. After `let winner = wait race catch return`, `winner == deadline` compares a compatible handle alternative by identity. If the quorum won with `none` as its payload, the winner is still the quorum handle. This does not allow structural comparison of collections containing handles. See [direct selection](design-decisions.md#adr-412--select-direct-operands-of-nested-compositions). Comparing two fresh calls is always false. To compare results, await both handles.

```relang statements
let u1 = await t1 catch return
let u2 = await t2 catch return
u1 == u2    // compares User values
```

```relang statements
let deadline = timer(30s)
let mixed = [t1, deadline]
mixed[0] == t1       // true, even though the result type widened
t1 == deadline       // false, different operations
// mixed == mixed    // Structural comparison is unavailable
```

A comparison returns `Bool` without narrowing either operand. Structural equality of data containing handles stays deferred, including lists, maps, tuples and records. See [ADR 10.3](design-decisions.md#adr-103--widen-the-result-type-of-a-handle-without-changing-identity).

---

## 12. Failure Equality

A `Failure` compares by variant and all fields, including `meta.id`, timestamps, execution metadata and nested causes. Runtime diagnostics linked to a failure are outside the language value. See [failure identity and propagation](relang-failures-proposal.md).

An inline call that propagates the same failure preserves its metadata. Comparing the original with its forwarded value gives `true` when all fields compare equal, subject to the ordinary `NaN` rule. Two independent failures with identical error descriptions have distinct IDs and compare unequal. To group incidents by cause, compare the relevant error fields explicitly.

```relang program
fn forward(f: Failure): Failure = f

fn compareFailures(first: Failure, second: Failure): Bool {
    forward(first) == second    // false for different IDs
}
```

---

## 13. Equality in Pattern Matching

Literal patterns use equality to match values.

```relang statements
match x {
    0 -> "zero"         // x == 0
    1 -> "one"          // x == 1
    _ -> "other"
}

match name {
    "Alice" -> "Hi Alice"
    "Bob" -> "Hi Bob"
    _ -> "Hello stranger"
}
```

---

## 14. Equality Summary

| Type | Equality basis |
|------|----------------|
| Primitives (same type) | Value equality |
| Direct `Int` and `Float` | Compile error |
| Unrelated primitive types | Compile error |
| `none` | Equal to `none` only |
| `Unit` | Always equal |
| `[T]` | Length + element equality (ordered) |
| `Map<K, V>` | Equal key sets and corresponding values |
| `Json` | Structure + content (objects unordered) |
| User-defined types | All fields equal |
| Sealed types | Same variant + content |
| Product (`A & B`) | Component-wise |
| Sum (`A \| B`) | Same variant + value |
| Awaitables | Logical identity |
| `Failure` | Variant, complete metadata, payload and nested causes |

---

## 15. Design Rationale

### 15.1 Why No Reference Equality?

ReLang values are immutable data. There's no meaningful concept of "same object" vs "equal object" when values can't change. Structural equality is simpler and more predictable.

### 15.2 Why restrict cross-type equality?

A comparison such as `0 == ""` usually signals a type mistake. ReLang diagnoses it at compile time. Requiring explicit numeric conversions keeps comparisons consistent with arithmetic and makes any loss of precision visible at the cast. Comparison of two values declared with the same union type preserves the distinction between alternatives.

### 15.3 Why Compare Awaitables by Identity?

Two handles created by calls with identical arguments refer to independent operations, can be at different stages and can resolve to different values. Comparing identity gives a stable answer at any stage and tells a caller which operation won a selection.

---

*End of proposal*
