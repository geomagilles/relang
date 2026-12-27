# 022 — Structural and mixed numeric equality

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76`

[§4.7](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#47-equality-and-conversions)

**Requires** 017, 020, 021

**Inventory** [OPS, TYPES, DATA](../../LANGUAGE.md)

## Acceptance

- Maps with reversed insertion order compare equal. Compare normalized records, lists, products and union tags recursively. `42 == 42.0` is true.
- Reject unrelated records, `42 == "42"` and structural comparisons containing handles. Test mixed comparison at 2⁵³, NaN and optional vs none.

## Compatibility and limits

Follow the pin’s Float widening rule. ADR 10.2 still proposes exact comparison. Direct handle identity is covered by 031.
