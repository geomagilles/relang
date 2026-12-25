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
let maybeFirst = items[0]?
```

Indices start at zero. Negative indices count from the end. Use `items[i]?` to get `none` when the index is outside the list. The unchecked form requires an in-range index for portable behavior.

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

These operations take [inline lambdas](relang-lambdas-proposal.md). The predicates `any` and `all` return `Bool`. They do not coordinate awaitables.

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

`sorted()` orders elements by value. `sortedBy` orders elements by the key produced by the lambda. Each operation leaves its input unchanged.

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
    let errors: [Int & Failure] = []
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

For a fixed number of handles, use the binary [coordination operators](relang-awaitables-proposal.md). The `and` result is a product and the `or` result is a union. Neither operator takes a list argument.

## 9. Maps

### 9.1 Construction

In v0.1 keys have type `String` or `Int`. An expected map type, including an optional map field, determines the interpretation of an object literal, including an empty literal. Keys must be literals of type `K` and values must match `V`. Duplicate keys in a map literal are compile errors. Key equality uses the values of the literals, so `1_000` and `1000` denote the same key.

```relang statements
let env: Map<String, String> = { "MODE": "test" }
let statuses: Map<Int, String> = { 200: "ok", 404: "missing" }
let empty: Map<String, Int> = {}
// let bad: Map<Int, String> = { 1: "a", 1: "b" }  // Duplicate key
```

Without an expected map type, an object literal with string keys constructs `Json`. Integer keys require a map context. Use an explicit type annotation if the expected type is ambiguous.

### 9.2 Lookup and update

For `m: Map<K, V>`, `m[k]` requires a key of type `K` and returns `V?`. Missing keys return `none`. If `V` is optional, a missing key and a stored `none` both read as `none`. The operation `m.put(k, v)` returns a new map with the key inserted or replaced, and accepts a computed key.

```relang statements
let counts: Map<String, Int> = { "pending": 2 }
let old: Int? = counts["done"]          // none
let updated = counts.put("done", 1)
let done: Int? = updated["done"]       // 1
let original: Int? = counts["done"]    // none
```

[Map equality](relang-equality-proposal.md#52-maps) compares key sets and corresponding values, independently of insertion order.

## 10. Durability

Checkpoints preserve lists, maps and the positions of active loops. An element containing a handle is restored by reference to the same execution's awaitable table. Resolved results remain available. See [checkpoint eligibility](relang-types-proposal.md#7-checkpoint-eligibility) for rules governing transfer to children and external operations.

## 11. Summary

- `[T]` preserves element order. `Map<K, V>` associates unique keys with values.
- Updates produce new collections.
- Lookup and search can return `none`.
- A batch can retain every outcome by waiting on previously created handles.
