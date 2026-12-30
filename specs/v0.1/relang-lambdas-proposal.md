# ReLang lambdas

## 1. Overview

Supply lambdas directly to built-in operations. Ordinary collection calls invoke
them during traversal. `earliest` retains a predicate for unaccepted handles. `compensateWith` registers a handler for a later explicit
compensation call. User code cannot store a lambda, return it as a value or
pass it to a user-defined function.

## 2. Basic Syntax

Lambdas are enclosed in braces `{ }` with an arrow `->` separating parameters from body.

### 2.1 Single Parameter

```relang
{ x -> x * 2 }
```

- `{ }` — braces delimit the lambda
- `x` — parameter name
- `->` — separates parameters from body
- `x * 2` — body (last expression is return value)

### 2.2 Multiple Parameters

```relang
{ a, b -> a + b }
```

### 2.3 No Parameters

When there are no parameters, omit the arrow:

```relang
{ 42 }
```

### 2.4 Multi-line Body

The last expression is the return value:

```relang
{ x ->
    let doubled = x * 2
    let result = doubled + 1
    result
}
```

---

## 3. Type Inference

Lambda parameter types are inferred from the context (the built-in operation):

```relang statements
[1, 2, 3].map { x -> x * 2 }        // x inferred as Int
["a", "b"].map { s -> s.length() }  // s inferred as String
```

Explicit type annotations when needed for clarity:

```relang
{ x: Int -> x * 2 }
{ x: Int, y: Int -> x + y }
```

---

## 4. Trailing Lambda Syntax

When a built-in operation takes a lambda, it can be placed outside parentheses.

### 4.1 Lambda Outside Parentheses

```relang statements
// Lambda inside parentheses (always valid)
[1, 2, 3].map({ x -> x * 2 })

// Trailing lambda: outside parentheses
[1, 2, 3].map { x -> x * 2 }
```

### 4.2 With Other Parameters

```relang statements
[1, 2, 3].reduce(0) { acc, x -> acc + x }
[1, 2, 3].fold("") { acc, x -> acc + x.toString() }
```

### 4.3 Lambda as Only Parameter

When the lambda is the only parameter, parentheses can be omitted:

```relang statements
items.forEach { x -> print(x) }
numbers.filter { x -> x > 0 }
```

### 4.4 Readability

Trailing lambdas read like built-in control structures:

```relang statements
items.forEach { item ->
    process(item)
    log(item)
}

users.filter { user -> user.isActive }
     .map { user -> user.name }
     .sorted()
```

---

## 5. Implicit Parameter: `it`

When a lambda has exactly one parameter, you can omit the declaration and use `it`:

```relang statements
// Explicit parameter
[1, 2, 3].map { x -> x * 2 }

// Implicit 'it'
[1, 2, 3].map { it * 2 }
[1, 2, 3].filter { it > 1 }
users.find { it.isActive }
```

Use `it` for short, simple lambdas. Use explicit names when:
- The lambda body is complex
- The name adds clarity
- There are nested lambdas (avoid `it` ambiguity)

```relang statements
// 'it' is clear
numbers.filter { it > 0 }

// Explicit name is clearer
users.filter { user -> user.age > 18 and user.isVerified }
```

---

## 6. Scope Access

An immediate collection lambda can read enclosing bindings and update
a visible `var`. Each iteration sees the preceding iteration's writes, even after
suspension. The enclosing code sees the final value. A declaration inside
the body creates a fresh binding for each input.

### 6.1 Accessing Outer Variables

```relang statements
let factor = 10
[1, 2, 3].map { x -> x * factor }  // uses 'factor' → [10, 20, 30]
```

### 6.2 Accessing Multiple Variables

```relang statements
let offset = 10
let scale = 2
[1, 2, 3].map { x -> x * scale + offset }  // uses both → [12, 14, 16]
```

### 6.3 Updating an enclosing variable

```relang statements
var total = 0
let totals = [60, 30, 50].map { amount ->
    total = total + amount
    total
}
// totals = [60, 90, 140], total = 140
```

A `map` body can queue a named child call such as `spawn sendReport(total)`.
The child receives the integer recorded for that call. Only the parent
can update its own `total`. v0.1 rejects `spawn { ... }` even for a lambda
without captures. See [ADR 9.1b](design-decisions.md#adr-91b--share-enclosing-bindings-with-inline-map).

### 6.4 Immediate and deferred invocation

An ordinary collection traversal runs its lambda during the call. Both
deferred callbacks retain immutable, checkpointable values. They can read
a captured handle's current recorded state. They can update their own
locals. Reading or writing an enclosing `var` is a compile-time error.
Copy a mutable threshold into a `let` before constructing the selection.

```relang statements
let cutoff = threshold
let approvals = reviews.earliest(2) { it.value() != none and it.value()!.score >= cutoff }
```

A [compensation handler](relang-spec-v0.1-canonique.md#69-explicit-compensation)
can run after the registering helper returns. The runtime retains the
association and required data with the original operation.

```relang program
fn reserve(trip: Trip): *Flight {
    return bookFlight(trip).compensateWith { ticket -> cancelFlight(ticket.id) }
}
```

Return a single handle or a list of handles. To report several failures
independently, return the individual corrections. A final expression
such as `[flight, hotel, car].concurrency(2)` both [limits the actions](relang-awaitables-proposal.md#62-limiting-actions-within-one-handler)
and returns the list. A returned `and` remains a single fail-fast
correction and triggers a warning when the compiler can identify it.

The compiler rejects `await cancelFlight(ticket.id)`
because the handler must finish without suspending. If the correction
needs to wait, return a named child's handle with `spawn`. See
[ADR 9.3](design-decisions.md#adr-93--check-effects-through-helpers-and-captured-values).

A `catch { f -> ... }` block handles a failure at the current expression.
It can return from the enclosing function where that return is legal.
It never registers a deferred handler.

## 7. Built-in Operations

An ordinary collection traversal visits input positions from first to last and invokes its lambda exactly once per visited position. Each invocation must return before the next begins. A panic stops the traversal and terminates the execution. `any`, `all` and `find` stop on a decisive result. `earliest` with a predicate visits unaccepted candidates at activation and after each event while open. It preserves first acceptances and stops on a full selection or a final shortfall. See the [stopping rules](relang-collections-proposal.md#4-transformations) and [checkpoint rules](relang-collections-proposal.md#10-durability).

### 7.1 Transformation

```relang statements
// map: transform each element
[1, 2, 3].map { it * 2 }                    // [2, 4, 6]

// flatMap: transform and flatten
[[1, 2], [3, 4]].flatMap { it }             // [1, 2, 3, 4]
```

### 7.2 Filtering

```relang statements
// filter: keep matching elements
[1, 2, 3, 4].filter { it > 2 }              // [3, 4]

// partition: split by predicate
[1, 2, 3, 4].partition { it % 2 == 0 }      // ([2, 4] & [1, 3])
```

### 7.3 Aggregation

```relang statements
// reduce: combine elements
[1, 2, 3].reduce(0) { acc, x -> acc + x }   // 6

// fold: like reduce with different accumulator type
[1, 2, 3].fold("") { acc, x -> acc + x.toString() }  // "123"
```

### 7.4 Search

```relang statements
// find: first matching element
[1, 2, 3].find { it > 1 }                   // 2 (or none)

// any: check if any matches
[1, 2, 3].any { it > 2 }                    // true

// all: check if all match
[1, 2, 3].all { it > 0 }                    // true
```

### 7.5 Ordering

`sortedBy` evaluates the selector once per element in input order. Sorting compares [cached keys](relang-collections-proposal.md#6-ordering), so the number of comparisons cannot change how many effects the selector starts.

```relang statements
// sortedBy: sort by key
users.sortedBy { it.name }

// groupBy: group by key
users.groupBy { it.department }
```

### 7.6 Waiting

`earliest` builds a handle with an optional predicate. Construction saves immutable captures. The first predicate pass runs when a wait depends on the selection or another suspension submits the queued work. The enclosing helper may already have returned.

```relang statements
let approvals = reviews.earliest(2) { it.value()?.approved ?? false }
```

The predicate receives pending, successful, failed and canceled handles. It must be pure, deterministic and non-suspending. Both `wait` and `await` are forbidden. Capture only immutable values. A captured handle retains its identity and exposes the current event snapshot. False can become true on a later pass. Accepted candidates keep their positions permanently. A shortfall is final once every input has resolved. Calling `concurrency(n)` changes dispatch policy and is forbidden in a predicate. Use `reviews.concurrency(3).earliest(2) { it.value()?.approved ?? false }` to configure external review requests before selection. The compiler checks named functions the predicate calls. See the [canonical rules](relang-spec-v0.1-canonique.md#68-selecting-from-a-list).

### 7.7 Iteration

```relang statements
// forEach: execute for each element
items.forEach { print(it) }
```

---

## 8. Restrictions

### 8.1 Cannot Store in Variables

Lambdas have no type — they cannot be assigned to variables:

```relang
// ✗ Error: lambdas cannot be stored
let double = { x -> x * 2 }

// ✓ Use inline
[1, 2, 3].map { x -> x * 2 }
```

### 8.2 Cannot Pass as Parameters

Functions cannot accept lambdas as parameters (no lambda type exists):

```relang
// ✗ Error: no lambda type
fn apply(x: Int, f: ???): Int {
    f(x)
}

// ✓ Use built-in operations
[x].map { it * 2 }.first()
```

### 8.3 No Return as Value

Functions cannot return lambdas:

```relang
// ✗ Error: no lambda type
fn multiplier(factor: Int): ??? {
    { x -> x * factor }
}
```

### 8.4 No Recursion

Lambdas cannot call themselves (they have no name):

```relang
// ✗ Error: cannot reference self
[1, 2, 3].map { n -> if n <= 1 { 1 } else { n * ??? } }

// ✓ Use a named function
fn factorial(n: Int): Int {
    if n <= 1 { 1 } else { n * factorial(n - 1) }
}
```

### 8.5 Await in map

The immediate bodies of `map`, `filter`, `find`, `any`, `all`, `reduce`
and `sortedBy` may suspend directly or through a helper. Each invocation
must finish before the next begins. Compare these two uses of `map`.

```relang program
fn load(url: String): !HttpResponse {
    return await http.get(url)
}

fn loadInOrder(urls: [String]): [!HttpResponse] {
    return urls.map { load(it) }
}

fn loadInOrderInline(urls: [String]): [!HttpResponse] {
    return urls.map { await http.get(it) }
}
```

Both mappings wait for the current request before creating the next.
The compiler warns about this sequencing in either form. On recovery,
resume the same invocation with its locals and previous results.

To overlap requests while keeping a fallback per URL, create the handles
first. Here `fallback` is an `HttpResponse`.

```relang statements
let responses = urls
    .map { http.get(it) }
    .concurrency(3)
    .map { await it catch fallback }
```

The second `map` waits on existing handles. Up to three requests can be
active while the workflow observes one input at a time. See the
[execution trace](design-decisions.md#adr-91--allow-ordered-effects-and-suspension-in-map).

The same rule applies to a search. Here `find` waits for each warehouse
in turn. If B can reserve the order, it skips C entirely.

```relang program
fn firstWarehouse(warehouses: [Warehouse], order: Order): !Warehouse? {
    return warehouses.find {
        await reserveIfAvailable(it.id, order) catch return
    }
}
```

Pre-creating all requests would change which reservations can happen.
The compiler can warn that fresh requests run sequentially. A search
stopping at a match is ordinary behavior. See [ADR 9.2](design-decisions.md#adr-92--allow-effects-in-immediate-collection-lambdas).

Inside either deferred callback, the compiler checks a nested traversal
and all of its inline helpers under the same restrictions. Both callbacks
must finish without suspending. An `earliest` predicate must also be pure.

### 8.6 Returning from map

The final expression supplies one result for the operation, such as a
mapped element, a predicate's `Bool`, an accumulator or a sort key.
An explicit `return` exits the nearest enclosing `fn`, even through
nested immediate collection lambdas. Compare these uses of `load` from §8.5.

```relang program
fn keepOutcomes(urls: [String]): [!HttpResponse] {
    return urls.map { load(it) }
}

fn requireResponses(urls: [String]): ![HttpResponse] {
    return urls.map { load(it) catch return }
}
```

If the second request fails, `load` returns a failure to its caller.
`keepOutcomes` keeps that value and visits the third URL.
`requireResponses` returns the failure immediately. It produces no
partial list and never creates the third request. Writing
`catch { f -> return f }` gives the same result. If you extract an
expression containing `catch return` into a helper, propagate again
at its call site to preserve early exit from the original function.

An explicit loop inside an immediate lambda can use `break` and
`continue`. Neither jump can cross the lambda boundary. A deferred `earliest` predicate or
`compensateWith` handler cannot exit its defining function, which may
already have returned. See [ADR 9.1a](design-decisions.md#adr-91a--let-return-in-map-exit-the-enclosing-function).

---

## 9. Comparison with Named Functions

| Aspect | Lambda | `fn` |
|--------|--------|------|
| Syntax | `{ x -> x * 2 }` | `fn name(...) { }` |
| Named | No | Yes |
| Storable | No | — |
| Has type | No | — |
| Scope access | Immediate collection lambdas share enclosing bindings. Deferred callbacks have separate capture rules. | **No** (closed) |
| `spawn` target | No | Yes, with transferable inputs and results |
| Recursion | No | Yes |
| Direct `wait` or `await` in body | Allowed in immediate collection lambdas | Yes |
| Explicit `return` | Exits the enclosing `fn` in immediate collection lambdas. Forbidden across a deferred boundary. | Exits this function |
| Use case | Inline with built-ins | Reusable logic |

**Key distinction:** Lambdas can access variables from enclosing scope (like `if`/`for` blocks). Named functions (`fn`) are **closed** — they have no access to the caller’s locals. Spawning also requires transferable arguments and results.

**Execution modes for `fn`:**
- `f()` — inline call, returns `T`
- `spawn f()` — parallel call, returns `*T` (awaitable)

---

## 10. Summary

```relang statements
// Single parameter
[1, 2, 3].map { x -> x * 2 }

// Implicit 'it'
[1, 2, 3].filter { it > 1 }

// Multiple parameters
[1, 2, 3].reduce(0) { acc, x -> acc + x }

// Scope access
let threshold = 10
items.filter { it.value > threshold }

// Chaining
users.filter { it.isActive }
     .map { it.name }
     .sorted()
```

**Key principles:**
- Pass lambdas directly to built-ins. `earliest` retains a predicate and `compensateWith` retains a handler.
- No lambda types — cannot store or pass
- Immediate collection lambdas share lexical bindings with the enclosing block. Only named functions can be spawned.
- Used exclusively with built-in operations (`map`, `filter`, `fold`, etc.)

---

*End of proposal*
