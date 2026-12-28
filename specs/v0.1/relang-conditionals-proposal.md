# ReLang Conditionals

*Control Flow and Pattern Matching*

---

## 1. Overview

ReLang provides three ways to choose a result or a control path.

| Construct | Use case |
|-----------|----------|
| `if` | Binary conditions |
| `match` | Pattern matching on values |
| `?.` / `??` | Optional handling |

`match` and `if` with an `else` branch can return values. An `if` without an `else` is a statement.

---

## 2. If Expression

### 2.1 Basic Form

```relang
if condition {
    thenBranch
} else {
    elseBranch
}
```

The condition must be `Bool`. Both branches must have compatible types.

### 2.2 As Expression

Use an `if` expression as an initializer when both branches produce a value.

```relang statements
let max = if a > b { a } else { b }

let status = if isActive { "active" } else { "inactive" }
```

### 2.3 As Statement

When no result is needed, use `if` as a statement.

```relang statements
if isDebug {
    print("Debug mode")
}
// When isDebug is false, execution continues after the block.
```

### 2.4 No Else-If

For multi-way conditions, use `match`. The grammar excludes `else if`.

```relang
// ✗ Not supported
if score >= 90 {
    "A"
} else if score >= 80 {
    "B"
}

// ✓ Use match instead
let grade = match {
    score >= 90 -> "A"
    score >= 80 -> "B"
    score >= 70 -> "C"
    _ -> "F"
}
```

This keeps `if` simple (binary only) and encourages `match` for complex branching.

### 2.5 No Implicit Truthiness

A condition requires a `Bool` value.

```relang
if count { ... }        // ✗ Compile error: Int is not Bool
if name { ... }         // ✗ Compile error: String is not Bool
if user != none { ... } // ✓ OK: comparison returns Bool
```

---

## 3. Match Expression

### 3.1 Two Forms of Match

Choose the form of `match` according to the input.

| Form | Syntax | Purpose |
|------|--------|---------|
| With subject | `match value { patterns }` | Pattern matching on a value |
| Subjectless | `match { conditions }` | Conditional dispatch |

#### Match with Subject — Pattern Matching

```relang
match value {
    pattern1 -> result1
    pattern2 -> result2
    _ -> defaultResult
}
```

Matches `value` against patterns in order. The first matching pattern executes.

An empty block after an arrow yields `unit`. Parenthesize an empty object to return it from an arm. The declared result type below supplies the map context.

```relang program
fn initialCounts(ready: Bool): Map<String, Int> {
    match ready {
        true -> ({ "ready": 1 })
        false -> ({})
    }
}
```

#### Subjectless Match — Conditional Dispatch

```relang
match {
    condition1 -> result1
    condition2 -> result2
    _ -> defaultResult
}
```

Evaluates boolean conditions in order. The first `true` condition executes. This replaces `else if` chains.

```relang statements
let grade = match {
    score >= 90 -> "A"
    score >= 80 -> "B"
    score >= 70 -> "C"
    _ -> "F"
}

let category = match {
    age < 13 -> "child"
    age < 20 -> "teenager"
    age < 65 -> "adult"
    _ -> "senior"
}
```

The `_` arm is required since the compiler cannot prove boolean expressions are exhaustive.

### 3.2 Patterns (Subject Form)

| Pattern | Example | Meaning |
|---------|---------|---------|
| Literal | `1 -> ...` | Match exact value |
| Type test | `is Int -> ...` | Match type, narrow original variable |
| Type binding | `n: Int -> ...` | Match type, bind to new name |
| Wildcard | `_ -> ...` | Match anything, discard |
| none | `none -> ...` | Match absence |

### 3.3 Matching Literals

```relang statements
let name = match day {
    1 -> "Monday"
    2 -> "Tuesday"
    3 -> "Wednesday"
    4 -> "Thursday"
    5 -> "Friday"
    6 -> "Saturday"
    7 -> "Sunday"
    _ -> "Invalid"
}
```

### 3.4 Matching Types

A type match can narrow an existing variable or bind a new name.

#### Type Test (`is Type`) — Flow Narrowing

When matching a variable, use `is Type` to narrow the original variable.

```relang statements
let description = match value {
    is Int -> "Integer: ${value}"
    is String -> "String: ${value}"
    is Bool -> "Boolean: ${value}"
}
```

The original `value` is narrowed to the matched type within each branch.

#### Type Binding (`name: Type`) — New Name

Bind explicitly when matching an expression or choosing a different name.

```relang statements
let description = match getData() {
    d: Int -> "Integer: ${d}"
    s: String -> "String: ${s}"
    b: Bool -> "Boolean: ${b}"
}
```

#### When to Use Each

| Pattern | Use When |
|---------|----------|
| `is Type` | Matching a variable — reuse its name |
| `name: Type` | Matching an expression, or want a new name |

```relang statements
// Variable — use is Type
let value: Int | String = getData()
match value {
    is Int -> compute(value)      // value is narrowed to Int
    is String -> parse(value)     // value is narrowed to String
}

// Expression — use name: Type
match await fetchUser() {
    u: User -> greet(u)
    f: Failure -> report(f)
}
```

#### Reading record fields

For a single field, use `is Declined -> explain(result.reason)` when matching `result`, or `d: Declined -> explain(d.reason)` when matching an expression. If the arm uses a field several times, a local binding can avoid repeated access.

```relang program
fn describe(result: ChargeResult): String {
    match result {
        is Declined -> {
            let Declined { reason } = result
            audit(reason)
            reason
        }
        _ -> "Other outcome"
    }
}
```

The [record binding](relang-variables-proposal.md#6-destructuring) belongs inside the arm. The following pattern is [deferred beyond v0.1](design-decisions.md#adr-112--defer-record-destructuring-in-match-patterns).

```relang reject
fn describe(result: ChargeResult): String {
    match result {
        Declined { reason } -> reason
        _ -> "Other outcome"
    }
}
```

#### Combining Type Matching with Conditions

To check a condition after a type match, use a nested `if` or a subjectless `match`.

```relang statements
// Type match + condition with nested if
match getData() {
    i: Int -> if i > 0 { "positive" } else { "non-positive" }
    s: String -> "string"
}

// Type match + multiple conditions with nested match
match getData() {
    i: Int -> match {
        i > 100 -> "large"
        i > 0 -> "small positive"
        _ -> "non-positive"
    }
    s: String -> "string"
}
```

The outer match identifies the type. The inner expression checks the value.

### 3.5 Matching Optional Values

```relang statements
match name {
    is String -> print("Name: ${name}")
    none -> print("No name provided")
}
```

### 3.6 Matching Sealed Types

```relang program
sealed type Shape = Circle | Square | Rectangle
type Circle : Shape { radius: Int }
type Square : Shape { side: Int }
type Rectangle : Shape { width: Int, height: Int }

fn area(shape: Shape): Float {
    match shape {
        is Circle -> {
            let radius = shape.radius as Float
            3.14 * radius * radius
        }
        is Square -> (shape.side * shape.side) as Float
        is Rectangle -> (shape.width * shape.height) as Float
    }
}
```

The compiler checks all variants listed in the [sealed declaration](relang-types-proposal.md#22-sealed-groups). Each arm of this example returns a `Float`.

### 3.7 Matching Sum Types

```relang statements
let result: Int | String = getValue()

match result {
    is Int -> print("Got number: ${result}")
    is String -> print("Got text: ${result}")
}
```

The compiler checks exhaustiveness after [normalizing the union](relang-types-proposal.md#42-union-normalization). For a successful optional value combined with failure, the match must account for absence as well as a present value and a failure.

```relang program
fn describe(result: String? | Failure): String {
    match result {
        value: String -> value
        none -> "missing"
        f: Failure -> "failed ${f.meta.id}"
    }
}
```

### 3.8 Wildcard Pattern

`_` matches anything and discards the value.

```relang statements
match value {
    0 -> "Zero"
    1 -> "One"
    _ -> "Other"
}
```

### 3.9 Exhaustiveness

The compiler rejects this incomplete match on `Shape`.

```relang
match shape {
    c: Circle -> c.radius
    // ✗ Compile error: missing cases for Square, Rectangle
}
```

Check coverage after expanding aliases, optionals and `!T`. A match on `!Shape` must cover the three shapes and `Failure`. A whole-group arm covers its remaining variants. Count a variant once even if the group and the variant both appear in a union. The compiler lists uncovered variants. Use `_` deliberately when the same behavior should also apply to future variants.

```relang statements
match shape {
    c: Circle -> c.radius
    _ -> 0  // Handles Square, Rectangle
}
```

---

## 4. Optional Operators

### 4.1 Safe Navigation (`?.`)

Use `?.` to access members of optional values. Use `?[` for [optional indexing and slicing](relang-spec-v0.1-canonique.md#43-collections). In `orders?[i]?.lines?[j]`, an absent order skips the member access and the second index.

```relang statements
let user: User? = getUser()
let name: String? = user?.profile?.name
```

If any step is `none`, the entire expression is `none`.

The following match has the same behavior.

```relang statements
let name: String? = match user {
    is User -> match user.profile {
        is Profile -> user.profile.name
        none -> none
    }
    none -> none
}
```

### 4.2 Null Coalescing (`??`)

Use `??` to provide a default value.

```relang statements
let user: User? = getUser()
let name: String = user?.name ?? "Anonymous"
```

The right side is only evaluated if the left side is `none`.

### 4.3 Force Unwrap (`!`)

Use `!` to require a present value.

```relang statements
let maybeName: String? = getName()
let name: String = maybeName!  // Panics if absent
```

If the value is `none`, the execution [panics](relang-spec-v0.1-canonique.md#36-panic). To propagate a failure, use `catch return`. For `T? | Failure`, `catch return` removes the failure alternative and retains the optional. See [optional results](relang-null-safety-proposal.md#37-optional-results-of-an-await).

### 4.4 Combining Operators

```relang statements
let user: User? = getUser()
let company: Company? = getCompany()

// Safe navigation + default
let city: String = user?.address?.city ?? "Unknown"

// Safe navigation + force unwrap
let email: String = user?.email!  // Panics if absent

// Chained safe navigation
let zip: String? = company?.headquarters?.address?.zipCode
```

---

## 5. Conditional Expressions Summary

### 5.1 When to Use What

| Scenario | Construct |
|----------|-----------|
| Binary choice | `if` / `else` |
| Multi-way conditions | `match { conditions }` (subjectless) |
| Multiple specific values | `match` with literals |
| Type discrimination (variable) | `match` with `is Type` |
| Type discrimination (expression) | `match` with `name: Type` |
| Type + condition | `match` with nested `if` or `match {}` |
| Optional handling (simple) | `?.`, `?[`, `??`, `!` |
| Optional handling (complex) | `match` with `none` |
| Sealed type dispatch | `match` (exhaustive) |

### 5.2 Expression Types

The following expressions have explicit result types.

```relang statements
// if returns the type of its branches
let x: Int = if cond { 1 } else { 2 }

// match returns the common type of all branches
let y: String = match n {
    1 -> "one"
    _ -> "other"
}

// ?. returns optional
let z: String? = user?.name

// ?? returns non-optional
let w: String = user?.name ?? "default"
```

---

## 6. Smart Casts

The compiler narrows a variable within the scope of a successful type check.

```relang statements
let name: String? = getName()

if name != none {
    // name is String here, not String?
    print(name.length())
}

match name {
    is String -> {
        // name is narrowed to String
        print(name.length())
    }
    none -> print("No name")
}
```

The `is Type` pattern leverages the same flow-sensitive narrowing as `if (x is T)`.

---

## 7. No Ternary Operator

Use `if`/`else` for a choice between two values.

```relang
// Not supported: condition ? then : else

// Use if/else instead:
let result = if condition { thenValue } else { elseValue }
```

The `if`/`else` expression is equally concise and more readable.

---

## 8. Summary

| Syntax | Purpose |
|--------|---------|
| `if c { a } else { b }` | Binary condition |
| `if c { a }` | Conditional statement |
| `match v { p -> r }` | Pattern matching on value |
| `match { c -> r }` | Conditional dispatch (multi-way if) |
| `is Type` | Type pattern with flow narrowing |
| `n: Type` | Type pattern with binding |
| `x?.y`, `xs?[i]`, `xs?[a..b]` | Optional navigation |
| `x ?? d` | Default value |
| `x!` | Force unwrap, panic on `none` |

**Key principles**

- An `if` expression requires an `else` branch
- `if` is binary only (no `else if` — use subjectless `match`)
- Only `Bool` for `if` conditions (no implicit truthiness)
- `match value {}` for pattern matching, `match {}` for conditional dispatch
- `match` must be exhaustive (subjectless requires `_`)
- `is Type` narrows the original variable
- `name: Type` binds to a new name (for expressions)
- No guards — use nested `if` or `match {}` for conditions after type matching
- Smart casts after type checks

---

*End of specification*
