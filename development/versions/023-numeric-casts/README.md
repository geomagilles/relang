# 023 — Strict and optional numeric casts

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76`

[§4.7](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#47-equality-and-conversions) · [§10.2](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#102-strings-and-expressions) · [Grammar](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/ReLangV01.g4)

**Requires** 013, 015

**Inventory** [OPS, NUM, TYPES](../../LANGUAGE.md)

## Acceptance

- `42.0 as Int` yields 42. Identity casts preserve the value and Int to Float can round. `1.5 as? Int` returns none.
- Strict fractional, infinite, NaN or out-of-range conversions panic. Reject unsupported pairs in both forms and the removed `as!` token.

## Compatibility and limits

Keep widening rules distinct from narrowing and parse errors. No unchecked conversion operator.
