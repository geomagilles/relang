# 047 — Reduce and stable sorting

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a`

[§4.3](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#43-collections) · [§5.2](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#52-inline-lambdas) · [§9.2](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation)

**Requires** 046

**Inventory** [LIST, SAVE, CALL](../../LANGUAGE.md)

## Acceptance

- `[1, 2].reduce(0) { a, x -> a + x }` yields 3. Sort a copy with sorted and retain source order for equal sortedBy keys.
- Empty input returns the initial value or empty list. A suspended key runs once per logical position even on sorted data. Reject incompatible accumulators and keys.

## Compatibility and limits

Keep key effects in input order. Confirm comparable key types in the binding guide and avoid replay through a comparator.
