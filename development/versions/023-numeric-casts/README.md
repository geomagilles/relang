# 023 — Strict and optional numeric casts

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `3195b864788809ef6384afd13fcf26a0c424f2ac`

[§4.7](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#47-equality-and-conversions) · [§10.2](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#102-strings-and-expressions) · [Grammar](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/ReLangV01.g4)

[ADR 10.2](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/design-decisions.md#adr-102--require-explicit-numeric-conversions)

**Requires** 013, 015

**Inventory** [OPS, NUM, TYPES](../../LANGUAGE.md)

## Acceptance

- `42.0 as Int` yields 42. Identity casts preserve the value and Int to Float can round. `1.5 as? Int` returns none.
- Under sufficient limits, convert finite integral binary64 values exactly, including ±2⁶³ and ±2⁶⁴. Convert the stored value of `1e30` to `1000000000000000019884624838656`.
- Fractional, infinite and NaN inputs panic under `as Int` and yield `none` under `as? Int`. Reject unsupported pairs in both forms and the removed `as!` token.

## Compatibility and limits

Retain the explicit Int-to-Float operation from 002. Round ties to even and produce signed infinity on binary64 overflow. Apply the pinned execution limits even for optional casts. Keep unsupported pairs distinct from value failures. No unchecked conversion operator.
