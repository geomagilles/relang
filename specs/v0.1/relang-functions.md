# ReLang Functions

*Named Functions and Return Semantics*

---

## 1. Overview

Functions are named, reusable blocks of code. Examples with the same name show alternative definitions in separate modules.

**Key characteristics:**
- **Self-contained**: Functions use their parameters and locals without capturing a caller's scope
- **Portable**: Can be exported, imported, and executed remotely (including via `spawn`)
- **Implicit return**: The last expression in a function body is the return value
- **Inferred types**: Return type annotations are optional — the compiler infers them

For why functions are self-contained and how `spawn` works, see [Execution Model](relang-execution-model.md).

---

## 2. Syntax

### 2.1 Declaration Forms

**Block body** — for multi-statement functions:

```text
fn name(parameters): ReturnType {
    body
}
```

**Expression body** — for single-expression functions:

```text
fn name(parameters): ReturnType = expression
```

The return type annotation is optional in both forms. If omitted, the compiler infers it from the body.

### 2.2 Examples

```relang
// Block body with explicit return type
fn double(x: Int): Int {
    x * 2
}

// Expression body (preferred for one-liners)
fn double(x: Int): Int = x * 2

// Inferred return type
fn double(x: Int) = x * 2

// Multiple parameters
fn add(a: Int, b: Int): Int = a + b

// No parameters
fn version(): String = "1.0.0"

// No meaningful return value (Unit)
fn log(msg: String) {
    print(msg)
}
```

A module can declare only one function per name. v0.1 user functions have concrete parameter types. To make an argument optional at the call site, provide a default.

#### Resolving calls

Functions and [constructors](relang-types-proposal.md#21-nominal-records) use the same call syntax. Match positional arguments to successive parameters or fields from left to right, then bind names in any order. Reject an unknown name, repeated binding, positional argument after a named one or missing required argument. An optional function parameter still needs an explicit default to allow omission. An omitted optional field without a default receives `none`.

Check supplied arguments and parameter defaults against their parameter types. Constructors, inline calls, `spawn` and built-ins never convert `Int` to `Float` or `Float` to `Int` implicitly. Apply the same rule to a declared return type, including a final expression.

```relang program
fn scale(value: Float, factor: Float = 2.0): Float = value * factor

fn doubleCount(count: Int): Float {
    // scale(count)                      // Compile error. Expected Float, found Int.
    // scale(1.0, factor: 2)             // Compile error, even for a literal.
    scale(count as Float)
}
```

Only built-ins may publish multiple signatures. Filter candidates by names and arity, then by static argument types. Discard candidates requiring numeric conversion. Reject a call unless exactly one candidate remains. For example, `timer(5s)` selects the `Duration` signature and `timer(now())` selects the `Timestamp` signature. A `Duration | Timestamp` argument requires narrowing before calling either. A two-argument `container.run` selects by its second argument (`[String]` or `ContainerOptions`).

#### Repeated positional types

The compiler warns when two or more positional arguments bind to parameters of the same normalized declared type, even in nonadjacent positions. A repeated group is exempt when every argument is a bare identifier spelled exactly like its own parameter, including case. A call remains valid. This applies to functions, including `spawn`, built-ins and actions, and to record and signal constructors. Compare the resolved parameter types after expanding aliases. Distinct nominal types remain different.

```relang program
type Airport = String

fn route(origin: Airport, stops: Int, destination: String): String {
    origin + " to " + destination
}
```

```relang statements
let origin = "CDG"
let destination = "LHR"
let outward = route(origin, 0, destination)         // OK. Both names match.
let back = route(destination, 0, origin)            // Warning. Check both names.
let direct = route("CDG", 0, "LHR")                 // Warning. Arguments 1 and 3 both bind to String.
let labeled = route("CDG", 0, destination: "LHR")    // OK
let child = spawn route("CDG", 0, "LHR")            // Same warning

// route(origin: "CDG", 0, "LHR")                    // Error. Positional after named.
// route("CDG", 0, origin: "LHR")                    // Error. Duplicate origin.
```

The [diagnostic](relang-spec-v0.1-canonique.md#103-compiler-and-editor-diagnostics) identifies all conflicting positions in one warning per call. Check the intended mapping before adding labels. Keep expression order, especially if evaluating an argument can suspend.

### 2.3 Parameters

**All parameters require type annotations:**

```relang program
fn greet(name: String, age: Int): String {
    "${name} is ${age} years old"
}
```

**Default values:**

```relang
fn greet(name: String, greeting: String = "Hello"): String {
    "${greeting}, ${name}!"
}

greet("Alice")                 // "Hello, Alice!"
greet("Alice", "Hi")           // "Hi, Alice!" with a warning for two positional Strings
greet("Alice", greeting: "Hi") // "Hi, Alice!" without a warning
```

**Named arguments:**

```relang
fn createUser(name: String, age: Int, active: Bool): User {
    User(name: name, age: age, active: active)
}

createUser(name: "Alice", age: 30, active: true)
createUser(age: 30, name: "Alice", active: true)  // Labels determine binding. Evaluation follows source order.
```

**Mixing positional and named** — positional must come first:

```relang
createUser("Alice", age: 30, active: true)  // OK
createUser(name: "Alice", 30, true)          // Error
```

**Parameters are immutable** — to derive a new value, shadow with `let`, or with `var` to reassign it:

```relang
fn process(count: Int): Int {
    count = count + 1     // Error: cannot reassign parameter
    count * 2
}

fn process(count: Int): Int {
    let count = count + 1 // OK: shadows parameter
    count * 2
}
```

### 2.4 Return Types

Every function has a return type. The annotation is optional — the compiler infers it from the body.

**Explicit return type:**

```relang program
fn double(x: Int): Int = x * 2
```

**Inferred return type:**

```relang program
fn double(x: Int) = x * 2  // Compiler infers: Int
```

**When to use explicit types:**
- Public API functions (documentation)
- Complex functions where intent should be clear
- When the inferred type might be surprising

**Unit type** — for functions with no meaningful return value:

- `Unit` — the type (capitalized)
- `unit` — the single value (lowercase, like `true`, `false`, `none`)

```relang
fn log(msg: String): Unit {
    print(msg)
}

// Equivalent — compiler infers Unit
fn log(msg: String) {
    print(msg)
}
```

In practice, you rarely write `unit` explicitly:

```relang program
// Only needed when branches must match types
fn process(flag: Bool): Unit {
    if flag { doWork() } else { unit }
}
```

**Absent values and failure propagation**

`Int.parse(s)` returns `none` for invalid integer text. Callers can match that absence. To propagate an existing failure, apply `catch return` to a result containing `Failure`. The inferred or declared return type must admit it. Applying `!` to an absent optional panics. Domain validation can use ordinary records or optionals. See the [failure model](relang-failures-proposal.md).

```relang program
fn find(list: [Int], value: Int): Int? {
    list.indexOf(value)
}

fn parse(s: String): Int? = Int.parse(s)
```

**Fallible functions** return a type that admits `Failure`. Write `!T` or `T | Failure`, or omit the annotation for inference. The compiler rejects `catch return` when a declared return type excludes the failure. Forwarding a whole result only requires `return`.

```relang program
fn load(url: String): !HttpResponse {
    return await http.get(url)
}

fn status(url: String) {   // inferred !Int
    let response = load(url) catch return
    return response.status
}
```

**Inferred suspension.** `status` can wait through `load`, even though it contains no `await`. The compiler infers this through the call graph and tooling shows it. There is no `suspend` or `sync` declaration. Purity is inferred the same way, with no `pure` modifier.

**Discarded results.** A statement may discard any result without a diagnostic. `sendEmail(user)` queues a command and moves on. `await sendEmail(user)` waits and ignores the outcome. `await sendEmail(user) catch return` returns early on failure.

---

## 3. Semantics

### 3.1 Implicit Return

The last expression in a function body is the return value:

```relang program
fn process(x: Int): Int {
    let y = x * 2
    let z = y + 1
    z  // returned
}

fn max(a: Int, b: Int): Int {
    if a > b { a } else { b }  // if-expression returned
}

fn describe(n: Int): String {
    match n {
        0 -> "zero"
        1 -> "one"
        _ -> "many"
    }  // match-expression returned
}
```

### 3.2 Early Return

Use `return` for early exit:

```relang program
fn divide(a: Int, b: Int): Int? {
    if b == 0 {
        return none
    }
    a / b
}

fn findFirst(list: [Int], target: Int): Int? {
    for x in list {
        if x == target {
            return x
        }
    }
    none
}
```

`return` is only needed for early exit. Start the return value on the same line. After a bare `return`, start any separate statement on a new line. Prefer implicit return otherwise.

A `return` inside an [immediate collection lambda](relang-lambdas-proposal.md#86-returning-from-map) exits the nearest enclosing `fn`. This also applies to `catch return`. Extracting the body into a named helper gives the helper its own return boundary.

The zero guard in `divide` returns `none` deliberately. Equivalently, use `a /? b`. Dividing −2⁶³ by −1 yields 2⁶³.

An inline caller can inspect a failure value returned by a function whose result type includes `Failure`. At a root or child boundary, a direct failure return has the same terminal state as an early return through `catch return`. A list containing that failure remains a successful result. See the [boundary rules](relang-failures-proposal.md#48-root-boundary).

### 3.3 Recursion

```relang program
fn factorial(n: Int): Int {
    if n <= 1 { 1 } else { n * factorial(n - 1) }
}
```

### 3.4 Hoisting

Functions can be called before their definition (mutual recursion):

```relang program
fn isEven(n: Int): Bool {
    if n == 0 { true } else { isOdd(n - 1) }
}

fn isOdd(n: Int): Bool {
    if n == 0 { false } else { isEven(n - 1) }
}
```

---

## 4. Restrictions

### 4.1 Self-Contained (No Scope Capture)

Pass data through parameters. A function can refer to local bindings and module declarations, including constants. It cannot capture another function’s local variables.

```relang
let rate = 0.1

fn applyRate(price: Int): Float {
    (price as Float) * (1.0 - rate)   // Error: cannot access 'rate'
}

// Correct: pass as parameter
fn applyRate(price: Int, rate: Float): Float {
    (price as Float) * (1.0 - rate)
}
```

See [Execution Model — Functions](relang-execution-model.md#3-functions) for why this restriction exists.

### 4.2 Top-Level Only

Functions must be defined at file level. Nested functions are not allowed:

```relang reject
fn outer(x: Int): Int {
    fn inner(y: Int): Int {  // Error: nested function
        y * 2
    }
    inner(x)
}
```

### 4.3 No Function Types

Functions cannot be stored in variables, passed as parameters, or returned:

```relang
fn apply(x: Int, f: ???): Int {  // No function type exists
    f(x)
}
```

Use lambdas with built-in operations instead (see next section).

---

## 5. Functions vs Lambdas

| Aspect | Function (`fn`) | Lambda (`{ }`) |
|--------|-----------------|----------------|
| Syntax | `fn name(x: Int): Int { x * 2 }` | `{ x -> x * 2 }` |
| Named | Yes | No |
| Recursive | Yes | No |
| Hoisted | Yes | No |
| Scope capture | **No** — self-contained | **Yes** — sees enclosing scope |
| Storable/passable | No | No (built-in arguments only) |
| Use case | Reusable logic | Inline with built-ins |

**Lambdas** supply operations to built-ins. Here the collection calls them during traversal.

```relang statements
[1, 2, 3].map { it * 2 }       // [2, 4, 6]
[1, 2, 3].filter { it > 1 }    // [2, 3]
users.find { it.active }
```

**Key distinction:**
- Functions are **self-contained**. A spawned call requires transferable arguments and results.
- Built-ins accept lambdas. An `earliest` predicate or a compensation handler can outlive its registering function within the same execution.

**Execution modes (functions only):**
- `f()` — inline call, returns the declared type
- `spawn f()` — parallel call, returns `*T`

See [Execution Model — Calling Modes](relang-execution-model.md#33-calling-modes) for details.

---

## 6. Quick Reference

| Form | Example |
|------|---------|
| Block body | `fn double(x: Int): Int { x * 2 }` |
| Expression body | `fn double(x: Int): Int = x * 2` |
| Inferred type | `fn double(x: Int) = x * 2` |
| No return (Unit) | `fn log(msg: String) { print(msg) }` |
| Default params | `fn greet(name: String, msg: String = "Hi") { ... }` |
| Early return | `if bad { return none }` |

---

## 7. Design Rationale

### 7.1 Why Implicit Return?

- **Consistency**: Same rule for functions and lambdas
- **Conciseness**: Less boilerplate for expression-oriented code
- **Precedent**: Rust, Ruby, Scala, Kotlin all use this approach

### 7.2 Why Expression Body `=`?

- Mirrors mathematical notation: `f(x) = x²`
- Clear visual distinction from block body
- Eliminates braces for one-liners

### 7.3 Why Inferred Return Types?

Return type annotations are optional — the compiler infers the type from the body.

The function always has a static return type; inference just means the programmer doesn't have to write it. This follows Kotlin's model.

Explicit types are recommended for public APIs because they:
- Document intent
- Enable better error messages
- Prevent accidental API changes when the body changes

### 7.4 Why Immutable Parameters?

- **No confusion about side effects** — calling `process(x)` cannot modify `x`
- **Clear data flow** — functions receive inputs (read-only), return outputs
- **Value semantics** — even if mutation were allowed, it wouldn't affect the caller

### 7.5 Why Unit Instead of none or Void?

`Unit` is the type for functions with no meaningful return value.

**Why not `none`?**
- `none` means "absence of a value" (used in optionals: `Int?`)
- `Unit` means "a value that carries no information"
- Conflating them causes type confusion

**Why not `void`?**
- In C/Java, `void` is not a real type — you can't have `List<void>`
- `Unit` is a proper type, usable in lists and other compound types

**Why `unit` literal instead of `()`?**
- `unit` is more readable and consistent with other literals (`true`, `false`, `none`)
- Follows the pattern: type is capitalized (`Unit`), value is lowercase (`unit`)

### 7.6 Why No Function Types?

See [Execution Model](relang-execution-model.md#32-self-contained-no-scope-capture) for the full rationale. In summary:
- **Distributed safety**: Closures can't be serialized safely with captures
- **Simplicity**: Avoids complex type system features (variance, higher-kinded types)
- **Lambdas suffice**: Built-in operations (`map`, `filter`) cover common cases

---

## See Also

- [Execution Model](relang-execution-model.md) — Durable execution, spawn, self-contained rationale
- [ReLang v0.1 Canonique](relang-spec-v0.1-canonique.md) — Awaitables and `await` core semantics

---

*End of specification*
