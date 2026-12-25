# ReLang Variables and Bindings (v0.1 profile)

*Local declarations, reassignment and immutable values*

---

## 1. Overview

Declare local variables with `let`. Reassignment changes the value bound to a local name while preserving its static type. User-defined record fields remain immutable.

## 2. Declarations

### 2.1 Inferred and explicit types

```relang statements
let x = 10
let name: String = "Alice"
```

### 2.2 Optional values

An explicit annotation identifies the expected type of a missing value.

```relang statements
let email: String? = none
```

## 3. Reassignment

```relang statements
let count = 0
count = count + 1

let n: Int = 1
n = 2
// n = "x"  // Compile error. Expected Int.
```

Reassignment also works with immutable collections. Keep the updated collection by rebinding the local variable.

```relang statements
let names: [String] = []
names = names.append("Alice")
```

For handles the compiler checks the entire binding for reassignment. Any reassignment loses the [handle shape](relang-types-proposal.md#44-handle-shape) from the declaration onward, even before the first assignment to that variable. Shadowing introduces a separate binding.

```relang statements
let original = timer(1s)
let current = original
let id = original.id
current = original or timer(2s)
let result = await current
```

Both values of `current` have type `*Timestamp`. The compiler rejects `current.id` before the reassignment and `current.awaitables()` afterwards. The original binding retains its primitive shape.

## 4. Shadowing

A new `let` inside a nested scope introduces a fresh binding. Its initializer still sees the outer binding. The outer value remains unchanged after the block.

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

let u = User { id: "u1", name: "Alice" }
// u.name = "Bob"   // Compile error. Fields are immutable.
let u2 = User { id: u.id, name: "Bob" }
```

## 6. Destructuring with `let`

Use a [tuple pattern](relang-tuples-proposal.md) when the value has a known product type.

```relang statements
let (a & b) = (1 & "ok")
```

Use `match` to handle alternatives of a union.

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

To propagate a failure instead of handling it locally, use `await e!`.

```relang statements
let resp = await http.get(url)!
```

## 8. Scope and recovery

Lexical scope determines name visibility. A checkpoint captures local values and their bindings, including shadowed outer bindings needed after a block. Recovery restores those bindings. A saved handle refers to the same entry in the execution's awaitable table. See [checkpoint eligibility](relang-types-proposal.md#7-checkpoint-eligibility).

## 9. Practical guidance

Prefer descriptive names. Keep shadowing local to short blocks. Use immutable updates, especially when another binding still refers to the original value.

## 10. Summary

- `let` introduces a local binding.
- Assignment keeps the binding's type.
- Record fields and collection elements are immutable.
- Snapshots preserve local state for recovery.
