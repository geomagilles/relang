# 017 — Closed variant declarations

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5`

[§4.5](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-spec-v0.1-canonique.md#45-named-data) · [Grammar](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/ReLangV01.g4)

**Requires** 016

**Inventory** [DATA, TYPES, SRC](../../LANGUAGE.md)

## Acceptance

- `sealed type S = A | B` accepts exactly the two declared records `type A : S {}` and `type B : S {}` of matching visibility.
- Reject missing, repeated, foreign, private-mismatched or unlisted variants and general inheritance. A restored B keeps its nominal tag.
- Construct a fieldless variant with `A()`. Reject `S()` and `A {}` as construction. Verify constructor visibility across modules.

## Compatibility and limits

Enumerate legacy open-ended sealed declarations before enforcing closure. Archive prior tags with their builds. Preserve nominal names in diagnostics.
