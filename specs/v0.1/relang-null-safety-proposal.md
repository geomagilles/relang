# ReLang Null Safety

*Representing Absence of Value*

---

## 1. Expected absence

A missing nickname is a valid result. If a reader sees `String?`, the value may be absent. With `String`, the reader can use it directly. The compiler checks this distinction before execution.

## 2. Handling optional values

Use `match` or an explicit check to handle both alternatives. Use `?.` to preserve absence, `??` to provide a default, or `!` to assert that a value is present and panic otherwise. See [union normalization](relang-types-proposal.md#42-union-normalization).

## 3. User-Facing Syntax

### 3.1 The `none` Value

`none` represents absence and is the only value of `None`. The type `String?` is equivalent to `String | None`.

```relang statements
let x: String? = none           // no value
let y: String? = "hello"        // has value
```

### 3.2 Optional Types with `?`

`T?` means "T or no value".

```relang statements
let name: String? = user.nickname   // might be none
let age: Int = user.age             // never none
```

### 3.3 Checking for none

Use a pattern to handle both alternatives.

```relang statements
match name {
    s: String -> print("Name: ${s}")
    none -> print("No name")
}
```

A comparison can narrow the type of the original binding.

```relang statements
if name != none {
    // name is String here (smart cast)
}
```

### 3.4 Safe Navigation

```relang statements
let len: Int? = user?.name?.length()    // none if any step is none
```

### 3.5 Default Values

```relang statements
let name: String = user.nickname ?? "Unknown"
```

### 3.6 Force unwrap

```relang statements
let nickname: String? = none
let required: String = nickname!       // Panics
```

The compiler rejects `missing!` for `let missing: None = none`. Removing `None` would leave no result type. In the example above, `nickname` has type `String?`, so the expression has type `String`.

Unwrapping an absent optional [panics](relang-spec-v0.1-canonique.md#36-panic) and terminates the execution. Use `!` only where the program guarantees a value. Prefer `match` or `??` when absence is expected.

### 3.7 Optional results of an await

`catch return` propagates an existing `Failure` unchanged and removes that alternative, preserving any optional success. The type checker applies this rule after [union normalization](relang-types-proposal.md#42-union-normalization). Repeated `Failure` alternatives collapse into one without suppressing propagation.

```relang program
fn nickname(task: *(String?)): String | Failure {
    let optional: String? = await task catch return
    optional ?? "Anonymous"
}
```

If `task` succeeds with `none`, this function returns `"Anonymous"`. If the task fails, `catch return` returns the same failure. To require a present success, write `(await task catch return)!`, which panics on `none`.

For `findName(): !String?` and `backupName(): String?`, parentheses decide
whether an absent primary result can reach the default.

```relang statements
let primaryMayBeAbsent = findName() catch backupName() ?? "Guest"
let alwaysPresent = (findName() catch backupName()) ?? "Guest"
```

The first expression applies `??` inside the fallback. A successful `none`
skips that entire fallback. The second applies `??` to either result.
Use `catch none` only when failure and successful absence should become
indistinguishable.

`!` applies to its immediate operand. In `await task!` it unwraps an optional handle, so the compiler rejects it when `task` is a plain `*T`.

A checked [conversion](relang-operators-proposal.md#81-type-conversion-as) follows the same split. `3.5 as Int` panics and `3.5 as? Int` returns `none`. [Safe arithmetic](relang-operators-proposal.md#23-safe-arithmetic) and [optional list access](relang-spec-v0.1-canonique.md#43-collections) also return `none` where the strict form panics.

## 4. Functions returning `Unit`

A function that finishes without a meaningful result has type `Unit` for its result. The compiler can infer that type. The sole value is `unit`.

```relang program
fn logMessage(msg: String): Unit {
    print(msg)
}
```

## 5. Reporting invalid input

The runtime constructs [failures](relang-failures-proposal.md). User code can return an existing failure or propagate it with `catch return`. There is no user-defined failure constructor or `raise` statement in v0.1. Return an optional or a domain result for expected validation outcomes.

```relang program
fn parseCount(text: String): Int? {
    Int.parse(text)
}

fn countOrZero(text: String): Int {
    parseCount(text) ?? 0
}
```

## 6. Absence and failure

| Value | Meaning | Example |
|-------|---------|---------|
| `none` | Expected absence | Cache miss, optional field |
| `Failure` | Failed operation | Network timeout |
| Panic | Violated local invariant, not a value | Failed forced unwrap, integer division by zero |

```relang statements
let cached: User? = lookupLocal(id)
let result: User | Failure = await db.getUser(id)
```

## 7. Internal representation

An implementation can use private representations for absence and unreachable code. The source language uses `None` for absence and `Unit` for completion without meaningful data. Snapshot encoding must preserve the difference between an absent value, a `unit` result and a failure.

## 8. Summary

| Syntax | Meaning |
|--------|---------|
| `None` | Singleton type of `none` |
| `T?` | Optional, equivalent to `T \| None` |
| `none` | Absence of value |
| `x?.y` | Optional member access |
| `xs?[i]`, `xs?[a..b]` | Optional index or slice, skipping selectors on `none` |
| `x ?? default` | Default if `none` |
| `x!` | Force unwrap, panic on `none` |
| `fn f() { }` | Inferred `Unit` result |

Failures propagate with `catch return`. A forced unwrap never does.

---

*End of specification*
