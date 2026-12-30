# ReLang Primitive Values (v0.1 profile)

*Core values and literals for durable workflows*

---

## 1. Overview

The core value types are `Int`, `Float`, `Bool`, `String`, `Bytes`, `Duration`, `Timestamp`, `Json`, `Unit`, `None` and `Failure`. Their values are immutable and can be saved in snapshots. The [type system](relang-types-proposal.md) expresses absence with `T?` and `none`.

## 2. Numeric types

### 2.1 `Int`

An `Int` is an arbitrary-precision integer. Literals have no fixed width. Arithmetic preserves the exact result subject to [execution resource limits](relang-spec-v0.1-canonique.md#integer-resource-limits).

```relang statements
let a: Int = 42
let b: Int = -17
let c: Int = 1_000_000
```

Arithmetic supports `+`, `-`, `*`, `/` and `%`. Integer division truncates toward zero. A nonzero remainder has the dividend's sign. Division and remainder by zero panic. Their [safe forms](relang-operators-proposal.md#23-safe-arithmetic) return `none` instead.

`Int.parse(s)` returns the exact integer for valid integer text and `none` for invalid text within the resource profile.

```relang statements
let count: Int? = Int.parse("42")               // 42
let invalid: Int? = Int.parse("forty-two")      // none
let large: Int? = Int.parse("18446744073709551615")  // 18446744073709551615
```

### 2.2 `Float`

A `Float` is an IEEE 754 binary64 value. Floating-point operations use IEEE 754 behavior, including signed infinities and NaN. For example, `1.0 / 0.0` produces positive infinity and `0.0 / 0.0` produces NaN. Neither panics, and the safe forms return the same values.

```relang statements
let x: Float = 3.14
let y: Float = -0.5
let z: Float = 1.0e6
```

### 2.3 Choosing a numeric type

The literal spelling determines the type. `42` is an `Int`, while `42.0` and `42e0` are `Float` values. This holds even when a binding, return type or parameter expects a different type. Arithmetic and comparison require matching numeric types. The remainder operator `%` requires two integers.

Convert an `Int` explicitly with `as Float`. Round to nearest binary64, ties to even, with signed infinity on overflow. For example, `9007199254740993 as Float` yields `9007199254740992.0`. See [ADR 10.2](design-decisions.md#adr-102--require-explicit-numeric-conversions).

The reverse conversion `x as Int` on a `Float` returns `Int` and panics unless the value is finite and integral. `x as? Int` returns `none` when any check fails. For example, `42.0 as? Int` yields 42 and `42.5 as? Int` yields `none`. See [type conversion](relang-operators-proposal.md#81-type-conversion-as).

## 3. Scalars

### 3.1 `Bool`

```relang statements
let ok: Bool = true
let failed: Bool = false
```

### 3.2 `String`

```relang statements
let s: String = "hello"
let msg: String = "order-${orderId}"
```

Ordinary strings interpolate `$name` and `${expr}`. [Object literal keys](relang-collections-proposal.md#91-construction) and [constant initializers](relang-modules-proposal.md#101-no-implicit-initialization) must be free of interpolation. In any string, `\$` stands for a literal dollar sign.

### 3.3 `Bytes`

```relang statements
let payload: Bytes = b"\x01\x02\x03"
```

## 4. Time primitives

Both types store whole milliseconds from −9223372036854775808 through 9223372036854775807 inclusive. A duration is a signed interval. A timestamp is an offset from the UTC Unix epoch. Check duration literals after unit scaling at compile time. For example, `9223372036854775807ms` fits while `9223372036854776s` exceeds the upper bound. [Time arithmetic](relang-operators-proposal.md#25-duration-arithmetic) checks the result at evaluation, with panic for strict overflow and `none` for safe overflow.

### 4.1 `Duration`

```relang statements
let d1: Duration = 5s
let d2: Duration = 200ms
let d3: Duration = 2h
```

### 4.2 `Timestamp`

```relang statements
let t: Timestamp = now()
let deadline: Timestamp = t + 30s
```

`now()` reads the executing machine's current UTC clock. Recovery preserves any captured `Timestamp`. A fresh call after recovery can return a later time.

## 5. `Json`

`Json` represents serializable dynamic data. Use it for external interfaces such as HTTP and OpenAPI, or for metadata with a variable shape. Prefer records for stable domain data.

```relang statements
let obj: Json = { "id": "u-1", "active": true }
let arr: Json = [1, 2, 3]
```

An object literal with string keys defaults to `Json`. In a context expecting a [map](relang-collections-proposal.md#9-maps), the same syntax constructs a typed map. An array literal in a `Json` context represents a JSON array. In a list context it constructs a homogeneous list.

[JSON construction](relang-spec-v0.1-canonique.md#43-collections) preserves integers exactly. A finite `Float` contributes its shortest round-tripping decimal value, with either zero becoming JSON zero. Infinity and NaN panic at insertion. A JSON number received directly keeps its exact mathematical value.

## 6. `Unit` and optional values

### 6.1 `Unit`

The singleton value `unit` has type `Unit`. A function without a meaningful result may declare `Unit` explicitly or rely on inference.

```relang program
fn log(msg: String): Unit {
    print(msg)
}
```

### 6.2 Absence

The singleton value `none` has type `None` and represents absence. Write `T?` for `T | None`. Neither `Some` nor `None` is a constructor.

```relang statements
let email: String? = none
```

## 7. `Failure`

An awaited effect can produce a `Failure`. The [failure model](relang-failures-proposal.md) describes the union alternatives and their metadata. An expected domain outcome, such as a declined payment, belongs to the domain's result type.

```relang statements
match await http.get(url) {
    r: HttpResponse -> use(r)
    f: Failure -> handleFailure(f)
}
```

## 8. Durability

Restoring a checkpoint restores the values it captured, including failure metadata and resolved results. See the [canonical specification](relang-spec-v0.1-canonique.md) for recovery around outstanding effects.

## 9. Summary

- Conversions between `Int` and `Float` require an explicit cast in either direction.
- `T?` includes `none`, while `Unit` has a single value `unit`.
- Snapshots preserve captured values. New clock reads observe current UTC time.
