# ReLang Collections (v0.1 profile)

*Immutable lists and maps for durable workflows*

---

## 1. Overview

A list `[T]` is an ordered sequence with one element type. A map `Map<K, V>` associates distinct keys with values. Both collections are immutable. Operations that change their contents return new values.

## 2. Lists

The element type can itself be a union or a record. Give an empty list an expected type.

```relang statements
let ids: [Int] = [1, 2, 3]
let names: [String] = ["a", "b"]
let users: [User] = []
let mixed: [Int | String] = [1, "two"]
```

For handles, infer a common success type by taking the union of the possible results. Keep the union of source types when every source is visible. This applies to list literals and to handle-valued branches in a transformation. See [handle inference](relang-spec-v0.1-canonique.md#61-effect-boundary).

```relang statements
let tasks = [stock, payment, shipment]
tasks.compensate() catch return
```

The three operations can produce different types. Each registration keeps its original input type and the list preserves the same handles. Repeating an alias preserves its list position but never duplicates its correction.

## 3. Basic operations

### 3.1 Size and emptiness

```relang statements
items.length()
items.isEmpty()
```

### 3.2 Index access

```relang statements
let first = items[0]
let last = items[-1]
let maybeFirst = items?[0]
```

Indices start at zero. Negative indices count from the end. `items[i]` panics when the index is outside the list. Use `items?[i]` to get `none` instead. Slices follow the same rule.

```relang statements
let items = [10, 20, 30]
let last = items?[-1]         // 30
let missing = items?[3]       // none
let subset = items?[1..10]    // none
```

For `items?[i]` and `items?[a..b]`, an absent list skips the selector entirely. On a present list evaluate the supplied expressions once from left to right, including the upper bound when the lower bound is `none`. An absent supplied operand yields `none`. Omission in `items?[..b]` or `items?[a..]` uses the ordinary slice default. In `items[i]?.name` the index is strict. Use `items?[i]?.name` for two optional steps.

### 3.3 Immutable construction

```relang statements
let xs = [1, 2, 3]
let ys = xs.append(4)     // xs remains [1, 2, 3]
let zs = ys.concat([5, 6])
```

## 4. Transformations

```relang statements
let doubled = xs.map { x -> x * 2 }
let positives = xs.filter { x -> x > 0 }
let total = xs.reduce(0) { acc, x -> acc + x }
let exists = xs.any { x -> x == target }
let allOk = xs.all { x -> x >= 0 }
```

Each of these transformations invokes its [inline lambda](relang-lambdas-proposal.md#7-built-in-operations) once per visited element in input order. Each invocation returns before the next begins. An action it starts may still be running. A panic stops iteration and terminates the execution.

The immediate bodies of `map`, `filter`, `find`, `any`, `all`, `reduce` and `sortedBy` can [await a result](relang-lambdas-proposal.md#85-await-in-map) directly or through a helper. They share enclosing bindings and the nearest function's return boundary. See [ADR 9.2](design-decisions.md#adr-92--allow-effects-in-immediate-collection-lambdas).

For example, the placement of `await` controls when requests can overlap. In `urls.map { await http.get(it) }`, a slow first request delays creation of the second. In `await urls.map { http.get(it) }`, the first wait comes after all the handles have been created. Both yield `[!HttpResponse]` in input order.

To propagate a failure, use `tasks.map { await it catch return }` inside a function that admits `Failure`. The first failure observed in input order [exits the function](relang-lambdas-proposal.md#86-returning-from-map). Successful completion yields the entire list of success values. An early return leaves previously created handles under the execution's usual ownership rules.

| Operation | Stop at the first element where | Result there | Result if none, including empty input |
|---|---|---|---|
| `any` | Predicate is true | `true` | `false` |
| `all` | Predicate is false | `false` | `true` |
| `find` | Predicate is true | Matching element | `none` |

These operations skip later invocations and the work they would have started. They leave existing handles under their ordinary ownership rules.

```relang statements
let valid = checks.all { await it catch false }
```

Here `checks` contains existing `*Bool` handles. A failed check gives `false` and ends observation. Later checks may already be running. Use `cancel()` explicitly if they should stop.

A reducer can wait on each input while requests overlap. On empty input it returns the initial accumulator without invoking the body.

```relang program
fn totalAmount(invoices: [Invoice]): !Int {
    let amounts = invoices.map { fetchAmount(it.id) }.concurrency(3)
    return amounts.reduce(0) { total, task ->
        total + (await task catch return)
    }
}
```

## 5. Search

```relang statements
let i: Int? = xs.indexOf(target)
let found: Int? = xs.find { x -> x > 10 }
```

Both operations return `none` when there is no match.

## 6. Ordering

```relang statements
let ordered = xs.sorted()
let reversed = xs.reverse()
let byAge = users.sortedBy { u -> u.age }
```

`sorted()` orders elements by value. `sortedBy` computes one key per input position, from first to last, before sorting. Comparisons use the saved keys and never call the selector. Repeated equal elements each get one selector invocation. Elements with equal keys keep their input order. Both operations leave their input unchanged.

```relang statements
let ordered = orders.sortedBy { order ->
    audit.record(order.id)
    order.total
}
```

For three orders this example creates three logical audit requests in input order, even when the orders are already sorted. An asynchronous selector also runs sequentially.

```relang statements
let ranked = customers.sortedBy { await fetchScore(it.id) catch 0 }
```

Each request settles before the next begins. A failed lookup contributes a key of zero. Equal scores keep their original order. The [action delivery rules](relang-spec-v0.1-canonique.md#9-checkpoint-and-delivery-rules) govern physical attempts.

## 7. Iteration and destructuring

```relang statements
for x in xs {
    process(x)
}

for (i & x) in xs.enumerate() {
    log("${i}: ${x}")
}
```

`enumerate()` pairs each element with its zero-based index. Loops are statements.

## 8. Dynamic batches

Create the handles up front and observe each one outside the lambda. The [canonical example](relang-spec-v0.1-canonique.md#11-short-canonical-example) returns every outcome. This variation collects only the indices and failures of unsuccessful requests for later inspection.

```relang program
fn failedRequests(urls: [String]): [Int & Failure] {
    let tasks = urls.map { url -> http.get(url) }
    var errors: [Int & Failure] = []
    for (index & task) in tasks.enumerate() {
        match await task {
            response: HttpResponse -> unit
            f: Failure -> {
                errors = errors.append((index & f))
            }
        }
    }
    errors
}
```

Calls can overlap. Results are collected in input order, so an earlier slow request may delay observation of a later success. An empty input returns an empty list. A failed request contributes a `Failure` value without canceling its siblings. The loop can suspend at each unresolved handle. No fixed checkpoint count follows from the batch size.

Choose the observation order independently of how the requests are created.

```relang statements
let tasks = urls.map { url -> http.get(url) }
let firstTen = await tasks.earliest(10) catch return
let chronological = await tasks.earliest() catch return
let positional = await tasks
```

Assume at least ten distinct requests. The first wait yields the first ten successes in durable order or `none` if ten become impossible. The second requires every distinct request to succeed. A single failure makes it resolve to `none`. The third gives one outcome per input position, including repeated aliases and failures. Use `wait` on the selection for its aligned [handles](relang-awaitables-proposal.md#34-selecting-from-a-list).

If only the outcomes matter, `await urls.map { http.get(it) }` preserves every input position. The mapping queues one request per URL before the wait. Runtime quotas can delay physical dispatch.

For a fixed number of handles, use the binary [coordination operators](relang-awaitables-proposal.md). The `and` result is a product and the `or` result is a union. Neither operator takes a list argument. No form cancels the remaining handles. Use `tasks.cancel()`.

`earliest(10)` counts distinct successes in resolution order. With a predicate, `earliest(10) { p(it) }` takes the first ten distinct acceptances, including pending or failed operations if they qualify. Revisit unaccepted handles on every event until the count is met or all candidates resolve. `wait` returns the direct handles and `await` collects `[!T]` in acceptance order. Both yield `none` on a shortfall. Selection leaves pending requests eligible for dispatch under their existing limits.

To request [compensation](relang-spec-v0.1-canonique.md#69-explicit-compensation) on registered effects, use `tasks.compensate()` directly. The call requests cancellation of pending targets before waiting and can correct independent successes in parallel.

### 8.1 Limiting active requests

```relang statements
let outcomes = await customers.map { fetchInvoices(it.id) }.concurrency(3)
```

The factory returns one handle per customer without suspending. The entire list exists before the wait. At most three distinct requests are active together. When one finishes, even with a failure, the runtime can start the next one immediately. The runtime need not wait for the other two requests to finish. If a cache returns `[a, b, a, c]`, the caller still gets four outcomes. Both references to A use one request and one slot.

```relang statements
let requests = urls.map { http.get(it) }.concurrency(3)
let selection = requests.earliest(5)
let firstFive = await selection catch return
requests.cancel()
```

With at least five distinct requests, the runtime can collect five successes over several refills. If five become impossible, `firstFive` is `none`. In either case `requests.cancel()` can remove queued requests before another slot is filled. Omit it to keep working and later collect `await requests`.

Use a strictly positive `Int`. Even an empty list panics on `concurrency(0)`. A request shared across lists must fit all their limits.

```relang statements
let a = http.get(urlA)
let b = http.get(urlB)
let c = http.get(urlC)
[b, a].concurrency(1)
[b, c].concurrency(1)
let outcomes = await [c, b, a]
```

A was created first. B needs both slots, so the runtime skips B and admits C. Once A and C settle, B takes both slots for one request. The outcomes still appear in C, B, A order.

For local recovery, `requests.map { await it catch fallback }` observes the existing requests one at a time. Their dispatch can still overlap. A failed request's fallback runs only at its input position.

Configure the list before the first actual suspension, including one inside a helper. An earlier transaction may already have committed some requests. Only uncommitted actions join the new group. See [R4](design-decisions.md#8-collection-concurrency) for composite inputs, late configuration and recovery.

## 9. Maps

### 9.1 Construction

In v0.1 keys have type `String` or `Int`. An expected map type, including an optional map field, determines the interpretation of an object literal, including an empty literal. Keys must be literals of type `K` and values must match `V`.

The compiler rejects interpolation in object literal keys, including those of `Json` objects. Escape a literal dollar sign as `\$`. For maps the compiler also rejects duplicate keys after decoding escapes and interpreting integer values. Use `put` for a key computed at runtime.

```relang statements
let env: Map<String, String> = { "MODE": "test" }
let statuses: Map<Int, String> = { 200: "ok", 404: "missing" }
let empty: Map<String, Int> = {}
let prices: Map<String, Int> = { "\$x": 1 }
let key = "k"
let updatedPrices = prices.put(key, 2)
```

Each declaration below is a separate compile error.

```relang
let dynamic: Map<String, Int> = { "$x": 1, "k": 2 }      // Interpolated key
let repeated: Map<Int, String> = { 1_000: "a", 1000: "b" }  // Same integer
let zero: Map<Int, String> = { -0: "a", 0: "b" }           // Same integer
```

Without an expected map type, an object literal with string keys constructs `Json`. Integer keys require a map context. Use an explicit type annotation if the expected type is ambiguous.

### 9.2 Lookup and update

For `m: Map<K, V>`, `m[k]` requires a key of type `K` and returns `V?`. `m?[k]` also accepts `Map<K, V>?` and `K?`. An absent map skips the key expression. An absent key in optional access and a missing key in either form yield `none`. If `V` is optional, a missing key and a stored `none` both read as `none`. The operation `m.put(k, v)` returns a new map with the key inserted or replaced, and accepts a computed key.

```relang statements
let counts: Map<String, Int> = { "pending": 2 }
let old: Int? = counts["done"]          // none
let updated = counts.put("done", 1)
let done: Int? = updated["done"]       // 1
let key: String? = none
let selected: Int? = counts?[key]      // none
let original: Int? = counts["done"]    // none
```

[Map equality](relang-equality-proposal.md#52-maps) compares key sets and corresponding values, independently of insertion order.

## 10. Durability

If a selector suspends, save the receiver, any completed lower bound and the continuation within the selector. Restore these before continuing in a fresh process. Never issue a command for a skipped selector or reissue a committed command on resume.

Checkpoints preserve lists, maps and the positions of active loops. For an active collection operation, also save its input, current index, continuation within the invocation and partial results, including accumulators or cached sort keys. If `audit.record` above returns a handle without suspending, all three commands stay queued until the next suspension or successful closure. Recovery reuses committed requests and completed keys. Local computation since the last checkpoint may repeat.

An element containing a handle is restored by reference to the same execution's awaitable table. Resolved results remain available. Restore creation ordinals and all [dispatch groups](relang-spec-v0.1-canonique.md#610-limiting-action-dispatch) with their membership and occupied slots. See [checkpoint eligibility](relang-types-proposal.md#7-checkpoint-eligibility) for rules governing transfer to children and external operations.

## 11. Summary

- `[T]` preserves element order. `Map<K, V>` associates unique keys with values.
- Updates produce new collections.
- Lookup and search can return `none`.
- A batch can retain every outcome by waiting on previously created handles.
