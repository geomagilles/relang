# 023 — Strict and optional numeric casts

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8`

[§4.7](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#47-equality-and-conversions) · [§10.2](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#102-strings-and-expressions) · [Grammar](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/ReLangV01.g4)

[ADR 10.2](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/design-decisions.md#adr-102--require-explicit-numeric-conversions)

**Requires** 013, 015

**Inventory** [OPS, NUM, TYPES](../../LANGUAGE.md)

## Acceptance

- `42.0 as Int` yields 42. Identity casts preserve the value and Int to Float can round. `1.5 as? Int` returns none.
- Strict fractional, infinite, NaN or out-of-range conversions panic. Reject unsupported pairs in both forms and the removed `as!` token.

## Compatibility and limits

Retain the explicit Int-to-Float operation from 002. Add checked narrowing and optional forms. Keep unsupported pairs distinct from value failures. No unchecked conversion operator.
