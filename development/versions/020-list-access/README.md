# 020 — List construction, indexing and slices

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a`

[§4.3](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#43-collections) · [§10.2](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#102-strings-and-expressions) · [Grammar](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/ReLangV01.g4)

**Requires** 013, 019

**Inventory** [LIST, OPS, SAVE](../../LANGUAGE.md)

## Acceptance

- `[10, 20][-1]` yields 20. Test inclusive, exclusive and open bounds, typed empty lists, immutable append and source order.
- An invalid strict index or slice panics. `xs[i]?` and `xs[a..b]?` yield none on bad bounds. Check all operands even when the receiver is absent.
- Verify `xs` followed by `[1]` on a new line produces a separate list expression. Preserve same-line indexing and check a multiline leading dot after an index.

## Compatibility and limits

Do not change range-loop bounds. Confirm edge and empty-slice semantics with the pinned guides before adding optimizations.
