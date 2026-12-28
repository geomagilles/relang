# 022 — Structural equality and same-type numeric comparisons

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5`

[§4.7](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-spec-v0.1-canonique.md#47-equality-and-conversions)

[ADR 10.2](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/design-decisions.md#adr-102--require-explicit-numeric-conversions)

**Requires** 020, 021, 023

**Inventory** [OPS, TYPES, DATA](../../LANGUAGE.md)

## Acceptance

- Maps with reversed insertion order compare equal. Compare normalized records, lists, products and union tags recursively. Reject `42 == 42.0`. Two values statically typed `Int | Float` holding 42 and 42.0 compare unequal by active alternative.
- Reject unrelated records, `42 == "42"` and structural comparisons containing handles. Reject both mixed operand orders for all six comparisons, including constants. Check same-type comparisons at 2⁵³, NaN and optional vs none.

## Compatibility and limits

Require author review of every previously mixed comparison. Preserve operation identity as a separate rule. Direct handle identity is covered by 031.
