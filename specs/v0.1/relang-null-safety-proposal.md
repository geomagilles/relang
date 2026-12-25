# ReLang Null Safety

*Representing Absence of Value*

---

## 1. Expected absence

A missing nickname is a valid result. If a reader sees `String?`, the value may be absent. With `String`, the reader can use it directly. The compiler checks this distinction before execution.

## 2. Handling optional values

Use `match` or an explicit check to handle both alternatives. Use `?.` to preserve absence, `??` to provide a default, or `!` to propagate a local failure when a required value is missing. See [union normalization](relang-types-proposal.md#42-union-normalization).

## 3. User-Facing Syntax

### 3.1 The `none` Value

`none` represents the absence of a value.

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
let required: String = nickname!       // Propagates ValueFailed
```

Unwrapping `none` creates and propagates a fresh `ValueFailed` with `operation = "unwrap"` and `meta.sourceId = none`. No external operation or suspension is involved. Prefer `match` or `??` when absence is expected.

### 3.7 Unwrapping an await result

For a value typed `T | Failure`, `!` propagates an existing `Failure` unchanged. It removes the `Failure` alternative first, preserving any optional success. The type checker applies this rule after [union normalization](relang-types-proposal.md#42-union-normalization). Repeated `Failure` alternatives collapse into one without suppressing propagation.

```relang program
fn nickname(task: *(String?)): String {
    let optional: String? = await task!
    optional ?? "Anonymous"
}
```

If `task` succeeds with `none`, this function returns `"Anonymous"`. If the task fails, the same failure propagates. To require a present success, unwrap the optional separately with `optional!`.

A checked [conversion](relang-operators-proposal.md#81-type-conversion-as) has its own failure path. For example, `3.5 as Int` returns `ValueFailed` with `operation = "convert"`. The forced form `3.5 as! Int` propagates it and `3.5 as? Int` returns `none`.

## 4. Functions returning `Unit`

A function that finishes without a meaningful result has type `Unit` for its result. The compiler can infer that type. The sole value is `unit`.

```relang program
fn logMessage(msg: String): Unit {
    print(msg)
}
```

## 5. Reporting invalid input

The runtime constructs [failures](relang-failures-proposal.md). User code can return an existing failure or propagate it with `!`. There is no user-defined failure constructor or `raise` statement in v0.1. Return an optional or a domain result for expected validation outcomes.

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
| `Failure` | Failed operation | Network timeout, failed forced unwrap |

```relang statements
let cached: User? = lookupLocal(id)
let result: User | Failure = await db.getUser(id)
```

## 7. Internal representation

An implementation can use private representations for absence and unreachable code. The source language uses `none`, `T?` and `Unit`. Snapshot encoding must preserve the difference between an absent value, a `unit` result and a failure.

## 8. Summary

| Syntax | Meaning |
|--------|---------|
| `T` | Non-optional, never `none` |
| `T?` | Optional, may be `none` |
| `none` | Absence of value |
| `x?.y` | Safe navigation |
| `x ?? default` | Default if `none` |
| `x!` | Force unwrap |
| `fn f() { }` | Inferred `Unit` result |

A forced unwrap of an absent value follows the same [propagation rules](relang-failures-proposal.md) as other failures.

---

*End of specification*
