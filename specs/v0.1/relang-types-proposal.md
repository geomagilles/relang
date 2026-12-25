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

### 2.2 Sealed groups

```relang program
sealed type PaymentStatus = Authorized | Declined
type Authorized : PaymentStatus { authId: String }
type Declined : PaymentStatus { reason: String }
```

The header enumerates every variant. Declare each listed record exactly once in the same module and name its parent after `:`. Unlisted variants and extensions in another module are compile errors. This relationship provides a closed set for exhaustive matching. General inheritance is outside v0.1.

```relang statements
match status {
    a: Authorized -> confirm(a.authId)
    d: Declined -> explain(d.reason)
}
```

## 3. Optionals

`T?` means `T | none`. The value `none` represents absence. Source code uses no `Some` or `None` constructors.

```relang statements
let email: String? = none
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

Expand aliases and optionals, flatten nested unions, remove duplicate alternatives and ignore declaration order when comparing types. A union with a single remaining alternative is that type. For example, awaiting a `*(T | Failure)` handle produces `T | Failure`. The failure alternative is preserved exactly once, and `!` still propagates it. Do not apply arithmetic promotion to merge distinct alternatives.

| Written type | Equivalent type |
|---|---|
| `A \| A` | `A` |
| `B \| (A \| B)` | `A \| B` |
| `T? \| Failure` | `T \| none \| Failure` |
| `Int \| Float` | Two distinct alternatives |

An exhaustive `match` must cover every remaining alternative. A wildcard covers any unhandled alternative. Matching tests arms in source order. Distinct alternatives of a union stay distinguishable even when their values would compare equal in a direct numeric comparison.

### 4.3 Race results

Given `a: *T` and `b: *T`, `await (a or b)` has type `T | Failure`. The result carries no branch index. If callers need the winning source, have each branch return a distinct record before composing the handles.

```relang program
type Primary { response: HttpResponse }
type Backup { response: HttpResponse }

fn fetchPrimary(url: String): Primary {
    Primary { response: await http.get(url)! }
}

fn fetchBackup(url: String): Backup {
    Backup { response: await http.get(url)! }
}

fn fetch(url: String, mirror: String): Primary | Backup | Failure {
    let a = spawn fetchPrimary(url)
    let b = spawn fetchBackup(mirror)
    await (a or b)
}
```

A timer also resolves to a value, a `Timestamp`. Tag a task returning `Timestamp` before racing it against a timer if the distinction matters. Handle aggregate failure separately from either success.

### 4.4 Handle shape

The type `*T` determines what `await` returns. The compiler tracks additional information about how a handle was created to check member access.

| Expression | Known shape | Additional members |
|---|---|---|
| Direct action, `timer`, `receive` or `spawn` | Primitive | `id` and `createdAt` |
| Direct awaitable `and` or `or` | Composite with ordered operand types | `awaitables()` |
| Arbitrary `*T` | Unknown | None |

All three support `await` and [status inspection](relang-lifecycle-proposal.md#2-read-only-inspection). Parentheses preserve shape. An inferred local keeps a known shape through direct aliasing if the binding is [never reassigned](relang-variables-proposal.md#3-reassignment).

An explicit type annotation, a parameter, a user function's return value, a merge of branches or extraction from a collection, record or tuple loses this information. A direct alias cannot recover lost shape. This restriction applies even if every branch creates a timer. It affects member access only. The handle still refers to the same runtime operation. See the [timer and race examples](relang-awaitables-proposal.md#33-introspection-and-dynamic-batches).

Even when the operands have unknown shapes, a direct composition has a known shape. Here the compiler knows that `parts` holds two timestamp handles. Both still support the common operations.

```relang program
fn inspect(a: *Timestamp, b: *Timestamp): Bool {
    let race = a or b
    let parts = race.awaitables()
    let (left & right) = parts
    left.isResolved() and right.isResolved()
}
```

```relang
let annotated: *Timestamp = timer(1s)
let merged = if flag { timer(2s) } else { timer(3s) }
let tasks = [timer(4s)]
annotated.id         // Compile error. Explicit annotation.
merged.createdAt     // Compile error. Branch merge.
tasks[0].id          // Compile error. Extracted element.
```

## 5. Structural equality

Values of a comparable record type compare field by field.

```relang
type Point { x: Int, y: Int }

Point { x: 1, y: 2 } == Point { x: 1, y: 2 }   // true
Point { x: 1, y: 2 } == Point { x: 1, y: 3 }   // false
```

See [equality](relang-equality-proposal.md) for numeric widening, variant comparison, metadata and restrictions on handles.

## 6. Domain outcomes and failures

`Declined` is an expected result of payment processing. A failure to reach the payment provider is an execution failure. The [failure model](relang-failures-proposal.md) defines the runtime-created variants. User code can match and propagate an existing `Failure`. It cannot manufacture one.

## 7. Checkpoint eligibility

Check a type recursively, including every field, tuple component, list element, map key and value, and every alternative of an optional, union or sealed group. Apply the rule to the entire type even when a particular collection is empty or the active variant contains no handle.

| Type | In a checkpoint | Across an execution or external-effect boundary |
|---|---|---|
| Core data, including `Json`, `Unit` and `Failure` | Captured by value | Transferable, subject to the receiving signature |
| Data composed entirely of transferable values | Captured recursively | Transferable |
| `*T` or a composite containing a handle | Store execution-local references into the awaitable table | Reject at compile time |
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

[Inline collection lambdas](relang-lambdas-proposal.md#85-no-await-inside-lambdas) cannot be stored or returned. The lambda body cannot contain `await`, but a named function called by a lambda may suspend. A checkpoint preserves its call frame and the enclosing collection operation's progress.

## 8. Schema evolution

A snapshot is tied to its execution's `codeVersion`. Keep the matching version available for suspended executions. A change of version requires an explicit migration. Without one, the runtime refuses recovery under the new version, even if a record change appears harmless.

## 9. Summary

- Records are nominal and immutable. Sealed groups enumerate their variants.
- Products preserve order. Unions normalize repeated alternatives.
- Checkpoints can preserve execution-local handles. Transfer requires a type free of handles.
