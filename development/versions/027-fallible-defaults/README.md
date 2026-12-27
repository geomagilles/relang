# 027 — Fallible signatures and lazy catch

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a`

[§4.4](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#44-products-and-unions) · [§5.1](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#51-named-functions) · [§6.2](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#62-wait-await-and-propagation) · [Failure §4.2](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-failures-proposal.md#42-handling-failures) · [Grammar](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/ReLangV01.g4) · [§7.1](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#71-unique-type)

**Requires** 026

**Inventory** [TYPES, FAIL, CALL](../../LANGUAGE.md)

## Acceptance

- `fn read(): !Int` can return a failure. `read() catch 0` yields 0 only for failure. Preserve a successful none. Group successive handlers from the left.
- Reject catch on a plain Int and an annotation omitting a possible failure. Distinguish `![Int]` from `[!Int]` and infer all active return alternatives.

## Compatibility and limits

Reserve catch with a migration diagnostic. Preserve ordinary default identifiers and silent discard. Keep old propagation working until 028–029.
