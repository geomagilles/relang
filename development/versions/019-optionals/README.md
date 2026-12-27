# 019 — Lazy defaults and optional navigation

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76`

[§4.2](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#42-optionals) · [§5.1](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#51-named-functions) · [§10.2](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#102-strings-and-expressions) · [Grammar](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/ReLangV01.g4)

**Requires** 016

**Inventory** [TYPES, OPS, FLOW](../../LANGUAGE.md)

## Acceptance

- `person?.name ?? fallback()` skips the fallback for a present name and calls it once on absence. Consecutive defaults group to the right.
- Skip absent member access. Exercise a call with effectful arguments in 021. Reject navigation to an unknown field. Distinguish `(Int?)?` from the default operator.
- `let x: Int? = none; x != none` yields false. A present value is usable inside a proven present branch. Reject arithmetic after a reassignment that may introduce absence.

## Compatibility and limits

000 rejects a typed optional compared with none (RL2006). Add the comparison here and retain it in 022. Guarded reads must be safe through restoration. Postfix unwrap follows the migration of legacy failure propagation in 029.
