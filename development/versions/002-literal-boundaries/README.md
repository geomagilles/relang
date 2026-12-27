# 002 — Scalar tokens and decimal exponents

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76`

[§4.1](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#41-values-and-literals) · [§10.2](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#102-strings-and-expressions) · [Grammar](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/ReLangV01.g4)

**Requires** 000

**Inventory** [NUM, VAL, SRC](../../LANGUAGE.md)

## Acceptance

- `1_2.5e+0_1` yields 125.0. Preserve the signed minimum with separators and decode a hex byte escape once.
- Reject misplaced separators, incomplete exponents, unrepresentable integers and malformed byte escapes at their source. Keep `1..2` a range.

## Compatibility and limits

Tightening token boundaries can split old inputs differently. Detect formerly accepted spellings and document repairs before rejection.
