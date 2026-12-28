# 035 — Stable winners without implicit cancellation

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5`

[§6.4](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-spec-v0.1-canonique.md#64-composition) · [§6.7](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-spec-v0.1-canonique.md#67-ownership-cancellation-and-observation) · [§10.2](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-spec-v0.1-canonique.md#102-strings-and-expressions) · [Failure §4.5](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-failures-proposal.md#45-aggregation-or)

**Requires** 034

**Inventory** [JOIN, HANDLE, FAIL](../../LANGUAGE.md)

## Acceptance

- `wait (a or b)` yields the winning handle. Await collects its value. Choose durable resolution order, then source position for a shared transition. Keep the loser live.
- A flat three-way failure has three causes. A parenthesized inner race keeps its identity. `a or a` keeps two cause positions with one operation.

## Compatibility and limits

Migrate automatic loser cancellation and .awaitables() callers to retained operands, wait and explicit cancel. Preserve pending external effects unless withdrawn.
