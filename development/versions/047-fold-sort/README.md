# 047 — Reduce and stable sorting

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8`

[§4.3](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#43-collections) · [§5.2](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#52-inline-lambdas) · [§9.2](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation)

**Requires** 046

**Inventory** [LIST, SAVE, CALL](../../LANGUAGE.md)

## Acceptance

- `[1, 2].reduce(0) { a, x -> a + x }` yields 3. Sort a copy with sorted and retain source order for equal sortedBy keys.
- Empty input returns the initial value or empty list. A suspended key runs once per logical position even on sorted data. Reject incompatible accumulators and keys.

## Compatibility and limits

Keep key effects in input order. Confirm comparable key types in the binding guide and avoid replay through a comparator.

## Ordering and scope

The pinned §5.2 defines visit order and stable ties. This implementation
uses the existing numeric order and supports the [name selector](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-lambdas-proposal.md#75-ordering)
with Unicode scalar ordering for strings. The [binding guide](../../../relang-docs/topics/reference-lists.md#sorting-a-copy)
records the homogeneous key requirement, tied signed zeros and NaNs last.
These tie and text rules are implementation choices where the target is silent.

Use [reduce](../../../relang-docs/examples/lists/reduce.re) for a sum.
A separate `sumOf` adds little here. Consider `groupBy` separately only
after specifying key restrictions, group order and the result type.
