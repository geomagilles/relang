# 050 — Select earliest successes

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a`

[§6.8](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#68-selecting-from-a-list) · [§6.10](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#610-limiting-action-dispatch) · [§9.2](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation) · [§6.4](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#64-composition)

**Requires** 049

**Inventory** [JOIN, LIST, HANDLE](../../LANGUAGE.md)

## Acceptance

- For `[a, a, b]`, `earliest(2)` constructs an `Awaitable<[!T]?, [*T]?>` without suspending. `wait s catch return` selects the original distinct handles in durable success order, ties by first position. `await s catch return` collects in that order. Omitted count means distinct size.
- Zero returns [] immediately. Negative or excessive counts panic. An impossible quorum resolves successfully to none, can win a race and bypasses catch.
- Guard `first != none` before indexing a successful selection. Compare the selected handle with the original timer even when its success type was widened. A shortfall must remain distinct from zero and a pending decision.

## Compatibility and limits

Keep list await positional. Never silently replace a failed race by none. Extend the existing cancellation and admission graph walks to every input.
