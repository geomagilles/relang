# ReLang Variables and Bindings (v0.1 profile)

*Local declarations, reassignment and immutable values*

---

## 1. Overview

Declare an immutable binding with `let` and a reassignable one with `var`. Reassignment changes the value bound to a `var` while preserving its static type. User-defined record fields remain immutable.

## 2. Declarations

### 2.1 Inferred and explicit types

```relang statements
let x = 10
let name: String = "Alice"
```

An annotation checks the initializer. Integer literals keep type `Int` even when the expected type is `Float`. Use a floating-point literal or an [explicit conversion](relang-primitives-proposal.md#23-choosing-a-numeric-type). The same rule applies to `const`, `let`, `var` and subsequent assignments.

```relang statements
let count = 42
// let size: Float = count   // Compile error. Expected Float, found Int.
var size = 0.0
// size = 42                 // Compile error. The variable has type Float.
size = count as Float
// var total: Int = size     // Compile error. Expected Int, found Float.
```

### 2.2 Optional values

An explicit annotation identifies the expected type of a missing value.

```relang statements
let email: String? = none
```

## 3. Reassignment

```relang statements
var count = 0
count = count + 1

var n: Int = 1
n = 2
// n = "x"      // Compile error. Expected Int.

let limit = 10
// limit = 20   // Compile error. `let` bindings are immutable.
```

Function parameters and loop iteration bindings are immutable. The compiler warns when a `var` is never reassigned. Use `const` for [compile-time constants](relang-modules-proposal.md#101-no-implicit-initialization).

Use [compound assignment](relang-spec-v0.1-canonique.md#51-named-functions) to update a mutable local using its current value. Read that value before the right side runs, even if it suspends.

```relang statements
var total = 10
total += 2 * 3          // 16
total /= 4              // 4
// total += 0.5         // Compile error. No implicit Int to Float conversion.
// let copy = total += 1  // Syntax error. Assignment is a statement.
```

Reassignment also works with immutable collections. Keep the updated collection by rebinding the local variable.

```relang statements
var names: [String] = []
names = names.append("Alice")
```

A `let` bound to a handle always names the same operation, even as that operation moves from pending to resolved. A `var` can name different operations over time. Either way, the current handle exposes its [identity and creation time](relang-awaitables-proposal.md#33-identity-and-metadata).

```relang statements
let original = timer(1s)
var current = original
let same = current == original       // true
current = original or timer(2s)
let changed = current != original    // true
let result = await current
```

An [immediate collection lambda](relang-lambdas-proposal.md#63-updating-an-enclosing-variable) can reassign an enclosing `var`. A write to that binding counts when checking whether the variable could be a `let`. A write to a shadowing declaration counts only for the inner binding.

## 4. Shadowing

A new `let` or `var` inside a nested scope introduces a fresh binding. Its initializer still sees the outer binding. The outer value remains unchanged after the block.

```relang statements
let x = 10

if x > 0 {
    let x = x + 1
    print(x)        // 11
}

print(x)            // 10
```

## 5. Immutable values

To change a field, create another value with the desired data.

```relang
type User { id: String, name: String }

let u = User(id: "u1", name: "Alice")
// u.name = "Bob"   // Compile error. Fields are immutable.
let u2 = User(id: u.id, name: "Bob")
```

## 6. Destructuring

Use a [tuple pattern](relang-tuples-proposal.md) when the value has a known product type.

```relang statements
let (a & b) = (1 & "ok")
```

Select one or more distinct fields in any order. The source type determines the record.
A mutable binding makes the extracted locals mutable. The record stays immutable.

```relang statements
let { reason } = decline
var { x, y } = point
let ({ price } & count) = item
```

For a union, [match the variant](relang-conditionals-proposal.md#34-matching-types) first. Use `is Declined` or `d: Declined` in the pattern and extract fields in the arm body.

## 7. Variables and `await`

An action returns a handle. Waiting on it produces a value or a failure.

```relang statements
let task = http.get(url)
let result = await task

match result {
    r: HttpResponse -> use(r)
    f: Failure -> handleFailure(f)
}
```

To propagate a failure instead of handling it locally, use `await e catch return`. The enclosing function's return type must admit `Failure`.

```relang statements
let resp = await http.get(url) catch return
```

## 8. Scope and recovery

Lexical scope determines name visibility. A checkpoint captures local values and their bindings, including shadowed outer bindings needed after a block. Recovery restores those bindings. A saved handle refers to the same entry in the execution's awaitable table. See [checkpoint eligibility](relang-types-proposal.md#7-checkpoint-eligibility).

## 9. Practical guidance

Prefer descriptive names. Keep shadowing local to short blocks. Use immutable updates, especially when another binding still refers to the original value.

## 10. Summary

- `let` introduces an immutable binding and `var` a reassignable one.
- Assignment keeps the binding's type.
- Record fields and collection elements are immutable.
- Snapshots preserve local state for recovery.
