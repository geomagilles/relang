# 017 — Closed variant declarations

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76`

[§4.5](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#45-named-data) · [Grammar](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/ReLangV01.g4)

**Requires** 009, 016

**Inventory** [DATA, TYPES, SRC](../../LANGUAGE.md)

## Acceptance

- `sealed type S = A | B` accepts exactly the two declared records `type A : S {}` and `type B : S {}` of matching visibility.
- Reject missing, repeated, foreign, private-mismatched or unlisted variants and general inheritance. A restored B keeps its nominal tag.

## Compatibility and limits

Enumerate legacy open-ended sealed declarations before enforcing closure. Archive prior tags with their builds. Preserve nominal names in diagnostics.
