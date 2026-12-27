# 034 — Join without canceling siblings

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76`

[§6.4](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#64-composition) · [§6.7](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#67-ownership-cancellation-and-observation) · [Failure §4.6](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-failures-proposal.md#46-aggregation-and)

**Requires** 032, 033

**Inventory** [JOIN, HANDLE, FAIL](../../LANGUAGE.md)

## Acceptance

- `wait (a and b)` selects original handles in operand order. Await collects the product. A first failure records one AndFailed cause and leaves b eligible.
- Test repeated operands, nested named joins, eager creation of both sides even after early failure, and Boolean short-circuiting separately.

## Compatibility and limits

Replace old automatic cancellation explicitly in affected examples before changing the default. Do not use ownership of a shared operand as a cancellation shortcut.
