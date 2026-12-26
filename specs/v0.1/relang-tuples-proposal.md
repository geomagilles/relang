# ReLang Tuples and Product Types (v0.1 profile)

*Tuple syntax, typing, and destructuring rules*

---

## 1. Overview

Tuples in ReLang v0.1 are expressed through **product types** with `&`.

Core mapping:

1. Type-level product: `A & B`
2. Value-level tuple: `(a & b)`

This proposal centralizes tuple behavior that is referenced by operators, awaitables, and the canonical spec.

---

## 2. Surface Syntax

### 2.1 Type Position

```relang program
type Pair = Int & String
```

```relang statements
let value: User & Orders = (user & orders)
```

### 2.2 Value Position

```relang statements
let pair = (42 & "ok")
let triple = (1 & "a" & true)
```

### 2.3 Canonical Rule

v0.1 uses `&` as the canonical tuple syntax.

`(a, b)` is **not** tuple syntax in v0.1.

---

## 3. Typing Rules

Given:

1. `e1 : A`
2. `e2 : B`

Then:

1. `(e1 & e2) : A & B`

Extended arity is left-associated:

1. `(a & b & c)` is typed as `((A & B) & C)` in core form.
2. Surface usage treats it as an n-ary tuple for readability.

---

## 4. Destructuring

Tuple destructuring uses the same `&` shape:

```relang statements
let pair: Int & String = (42 & "ok")
let (i & s) = pair
```

Nested destructuring is valid if the shape matches:

```relang statements
let nested = ((1 & 2) & "x")
let ((a & b) & label) = nested
```

Shape/type mismatches are compile errors.

---

## 5. Coordination Interop (`and`)

For awaitables:

```text
*A and *B : *(A & B)
```

Example:

```relang statements
let joined = getUser() and getOrders()
let (user & orders) = await joined catch return
```

`and` does not introduce a separate tuple model; it reuses the same product type.

---

## 6. Equality and Serialization

1. Tuple values are immutable data.
2. Equality is structural (component-wise equality).
3. Tuple values crossing checkpoints must remain serializable under normal v0.1 durability rules.

---

## 7. Non-Goals (v0.1)

1. No comma-based tuple syntax.
2. No tuple field names.
3. No dedicated tuple methods in the language core.

---

## 8. References

1. `relang-spec-v0.1-canonique.md` (canonical syntax and grammar)
2. `relang-types-proposal.md` (products/unions in the type model)
3. `relang-operators-proposal.md` (`&` and `and` typing)
4. `relang-awaitables-proposal.md` (`and` coordination semantics)

---

*End of v0.1 tuple profile*
