# ReLang Type System (v0.1 profile)

*Immutable user data, exhaustive matching and durable state*

---

## 1. Overview

ReLang v0.1 uses nominal records, sealed groups, products and unions. The type checker can determine whether a value may survive a checkpoint or cross an execution boundary from its type. See the [canonical specification](relang-spec-v0.1-canonique.md) for the language contract.

## 2. User types

### 2.1 Nominal records

```relang program
type User {
    id: String,
    email: String?
}
```

A record declaration introduces a distinct type. Each field has a declared type and an immutable value. An omitted field takes its declared default, or `none` if optional and no default is specified. Omitting a required field is a compile error. Update a record by constructing a new value with the desired fields. Two record types with identical fields remain distinct.

Construct a record with parentheses. Positional arguments follow field declaration order. After the first named argument, supply every remaining argument by name. Apply the same rules to sealed variants and signal payloads. Supplied arguments evaluate in source order before omitted defaults in declaration order.

```relang statements
let guest = User("u1")                              // email is none
let member = User("u2", email: "alice@example.com")
let copy = User(email: member.email, id: member.id)
let User { id } = copy                              // Field binding
```

With two or more positional arguments for the same declared type, the compiler [warns about a possible mix-up](relang-functions.md#repeated-positional-types). Adding labels documents the mapping and protects it against field reordering. Keep braces for declarations and bindings. Replace an old shorthand initializer such as `User { id }` with `User(id: id)`.

A transparent alias still accepts its underlying type. Use a single-field record when accidentally swapping IDs would be a programming error.

```relang program
type Label = String
type OrderId { value: String }
type PaymentId { value: String }

fn orderId(raw: String): OrderId = OrderId(raw)
fn orderKey(id: OrderId): String = id.value
```

`orderKey` rejects a `PaymentId`. A record keeps its field on the wire. Extract `id.value` when an adapter expects a string.

### 2.2 Sealed groups

```relang program
sealed type PaymentStatus = Authorized | Declined
type Authorized : PaymentStatus { authId: String }
type Declined : PaymentStatus { reason: String }
```

The header enumerates every variant. Declare each listed record exactly once in the same module with the same visibility and name its parent after `:`. Unlisted variants and extensions in another module are compile errors. This relationship provides a closed set for exhaustive matching. General inheritance is outside v0.1. Construct an individual variant with `Authorized(authId)` or `Declined(reason: message)`. The sealed group `PaymentStatus` has no constructor.

```relang statements
match status {
    a: Authorized -> confirm(a.authId)
    d: Declined -> explain(d.reason)
}
```

## 3. Optionals

`T?` means `T | None`. The built-in type `None` has exactly one value, `none`. A present value needs no wrapper. Use the literal `none` for absence. There is no `None()` constructor.

```relang statements
let missing: None = none
let email: String? = missing
let address: String | None = email
let result: Unit? = unit  // present, distinct from none
```

`(T?)?` has the same alternatives as `T?`. Use parentheses for nested optionals because `??` is the default-value operator. The handle prefix binds more tightly than the optional suffix. Thus `*T?` means `(*T)?`, an optional handle. Write `*(T?)` for a handle that may resolve to an absent value.

## 4. Products and unions

A product carries all components. A union carries one alternative.

```relang statements
let p: Int & String = (42 & "ok")
let v: Int | String = 42
```

### 4.1 Products

`&` binds more tightly than `|` in types. `A & B | Failure` means `(A & B) | Failure`. Product order and multiplicity matter. See [tuples](relang-tuples-proposal.md) for grouping and destructuring.

### 4.2 Union normalization

In type position `!T` is shorthand for `T | Failure`. Expand aliases, fallible types and optionals, flatten nested unions, remove duplicate alternatives and ignore declaration order when comparing types. A union with a single remaining alternative is that type. For example, awaiting a `*(T | Failure)` handle produces `T | Failure`. The failure alternative is preserved exactly once, and `catch return` still propagates it. Keep `Int` and `Float` distinct throughout normalization.

| Written type | Equivalent type |
|---|---|
| `A \| A` | `A` |
| `B \| (A \| B)` | `A \| B` |
| `T? \| Failure` | `T \| None \| Failure` |
| `!User?` | `User \| None \| Failure` |
| `!*User` | `*User \| Failure` |
| `*!User` | `*(User \| Failure)` |
| `[!User]` | `[User \| Failure]` |
| `![User]` | `[User] \| Failure` |
| `Int \| Float` | Two distinct alternatives |

An exhaustive `match` must cover every remaining alternative. A wildcard covers any unhandled alternative. Matching tests arms in source order. Two values of `Int | Float` holding `42` and `42.0` compare unequal because their alternatives differ. After narrowing to `Int` and `Float`, a direct comparison requires an explicit conversion.

### 4.3 Race results

Given two requests for `T`, `await (a or b)` has type `T | Failure`. The result carries no branch index. With `let race = a or b`, `wait race` has type `!*T`. Compare the winner with `a` or `b` after handling failure. If both fail, `await race` and `wait race` yield the same `OrFailed`. If the winning source must travel with the value, have each branch return a distinct record before composing the handles.

```relang program
type Primary { response: HttpResponse }
type Backup { response: HttpResponse }

fn fetchPrimary(url: String): Primary | Failure {
    Primary(response: await http.get(url) catch return)
}

fn fetchBackup(url: String): Backup | Failure {
    Backup(response: await http.get(url) catch return)
}

fn fetch(url: String, mirror: String): Primary | Backup | Failure {
    let a = spawn fetchPrimary(url)
    let b = spawn fetchBackup(mirror)
    await (a or b)
}
```

A timer also resolves to a value, a `Timestamp`. Tag a task returning `Timestamp` before racing it against a timer if the distinction matters. Handle aggregate failure separately from either success.

### 4.4 Handles

The type `*T` determines what `await` returns. Every handle also supports `id`, `createdAt`, [status inspection](relang-lifecycle-proposal.md#2-read-only-inspection), `cancel()`, [compensation](relang-spec-v0.1-canonique.md#69-explicit-compensation) and identity comparison. Annotations, parameters, function results, branch merges and collection extraction preserve all of these.

```relang program
fn sameOperation(a: *Timestamp, b: *Timestamp): Bool {
    log(a.id)
    return a == b
}
```

The full type `Awaitable<T, S>` pairs the success type `T` with a direct selection `S`. For `h` of that type, `wait h` yields `!S` and `await h` yields `!T`. A primitive producing `T` infers `Awaitable<T, *T>`. With `a: *A` and `b: *B`, a join has type `Awaitable<A & B, *A & *B>` and a race has type `Awaitable<A | B, *A | *B>`. Any `earliest` form on `[*T]` has type `Awaitable<[!T]?, [*T]?>`.

A binding or signature using `*T` hides `S`. Applying `wait` to that binding is a static error. Inference and explicit full signatures can preserve the source contract. See [ADR 4.10](design-decisions.md#adr-410--type-awaitables-by-result-and-source). Keep the original handles to inspect unsuccessful branches.

A list of `Awaitable<A, S>` and `Awaitable<B, R>` infers `[Awaitable<A | B, S | R>]`. Normalize each union separately. If one input hides its source, infer `[*(A | B)]`. Apply the same rule to a transformation with handle-valued branches. Widening preserves operation IDs and registrations. A precise alias retains its original type. See [mixed lists](relang-spec-v0.1-canonique.md#61-effect-boundary).

## 5. Structural equality

Values of a comparable record type compare field by field.

```relang
type Point { x: Int, y: Int }

Point(x: 1, y: 2) == Point(x: 1, y: 2)   // true
Point(x: 1, y: 2) == Point(x: 1, y: 3)   // false
```

See [equality](relang-equality-proposal.md) for numeric comparison, variant comparison, failure metadata and handle identity.

## 6. Domain outcomes and failures

`Declined` is an expected result of payment processing. A failure to reach the payment provider is an execution failure. The [failure model](relang-failures-proposal.md) defines the runtime-created variants. User code can match and propagate an existing `Failure`. It cannot manufacture one.

## 7. Checkpoint eligibility

Check a type recursively, including every field, tuple component, list element, map key and value, and every alternative of an optional, union or sealed group. Apply the rule to the entire type even when a particular collection is empty or the active variant contains no handle.

| Type | In a checkpoint | Across an execution or external-effect boundary |
|---|---|---|
| Core data, including `Json`, `Unit`, `None` and `Failure` | Captured by value | Transferable, subject to the receiving signature |
| Data composed entirely of transferable values | Captured recursively | Transferable |
| `*T`, `Awaitable<T, S>` or a composite containing a handle | Store execution-local references into the awaitable table | Reject at compile time |
| Closures, function values or live host objects | Ineligible | Ineligible |

An inline call can accept or return a handle in the same execution. A `spawn` cannot take a handle or return one from its child. Likewise, action and signal payloads cannot carry handles. A list such as `[*HttpResponse]` can survive a suspension in its owning execution. Multiple references to the same entry still observe that entry after recovery.

```relang statements
let tasks = urls.map { url -> http.get(url) }
// spawn consume(tasks)  // Compile error. The child cannot own the parent's handles.
for task in tasks {
    let result = await task
    report(result)
}
```

[Inline collection lambdas](relang-lambdas-proposal.md#85-await-in-map) cannot be stored or returned. An immediate collection lambda can suspend directly at `await` or inside a named helper. A checkpoint preserves the current invocation and the enclosing traversal's progress. Later positions wait for this invocation to return.

## 8. Schema evolution

A snapshot is tied to its execution's `codeVersion`. Keep the matching version available for suspended executions. A change of version requires an explicit migration. Without one, the runtime refuses recovery under the new version, even if a record change appears harmless.

## 9. Summary

- Records are nominal and immutable. Sealed groups enumerate their variants.
- Products preserve order. Unions normalize repeated alternatives.
- Checkpoints can preserve execution-local handles. Transfer requires a type free of handles.
