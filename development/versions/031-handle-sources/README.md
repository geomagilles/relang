# 031 — Handle contracts, identity and observations

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a`

[§4.4](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#44-products-and-unions) · [§4.7](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#47-equality-and-conversions) · [§6.1](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#61-effect-boundary) · [§6.3](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#63-startup-and-identity) · [§6.7](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#67-ownership-cancellation-and-observation) · [Grammar](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/ReLangV01.g4)

**Requires** 030

**Inventory** [HANDLE, TYPES, SAVE](../../LANGUAGE.md)

## Acceptance

- A primitive has type `Awaitable<T, *T>`. Aliases, inferred returns and homogeneous extraction retain the direct source, id and createdAt. Explicit `*T` hides the source only.
- Reject wrong arity and casts restoring hidden sources. Compare any two handles by identity without narrowing. Distinct creations differ. Saved reads can differ from fresh reads.
- Use an allowed identity cast as a positive control. Hide S with an explicit `*T` binding. Reassign or merge different compatible handles and verify that neither a cast nor a declared expected source can restore S.
- Compare a union source `*Int | (*Int & *Int) | [*Int]` with a compatible handle. An active alias compares equal. A different handle, product, list or absent optional compares unequal. Test both operators without static narrowing. Reject product-to-product and list-to-list structural comparison with handles.

## Compatibility and limits

Retain id and createdAt as fields. Preserve old composition inspection until direct selection is available. Reject structural comparisons containing handles.
