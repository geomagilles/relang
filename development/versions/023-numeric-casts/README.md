# 023 — Strict and optional numeric casts

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5`

[§4.7](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-spec-v0.1-canonique.md#47-equality-and-conversions) · [§10.2](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-spec-v0.1-canonique.md#102-strings-and-expressions) · [Grammar](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/ReLangV01.g4)

[ADR 10.2](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/design-decisions.md#adr-102--require-explicit-numeric-conversions)

**Requires** 013, 015

**Inventory** [OPS, NUM, TYPES](../../LANGUAGE.md)

## Acceptance

- `42.0 as Int` yields 42. Identity casts preserve the value and Int to Float can round. `1.5 as? Int` returns none.
- Strict fractional, infinite, NaN or out-of-range conversions panic. Reject unsupported pairs in both forms and the removed `as!` token.

## Compatibility and limits

Retain the explicit Int-to-Float operation from 002. Add checked narrowing and optional forms. Keep unsupported pairs distinct from value failures. No unchecked conversion operator.
