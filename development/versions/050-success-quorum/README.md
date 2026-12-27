# 050 — Select earliest successes

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76`

[§6.8](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#68-selecting-from-a-list) · [§6.10](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#610-limiting-action-dispatch) · [§9.2](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation) · [§6.4](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#64-composition)

**Requires** 049

**Inventory** [JOIN, LIST, HANDLE](../../LANGUAGE.md)

## Acceptance

- For [a, a, b], earliest(2) returns distinct handles in durable success order, ties by first input position. Await collects in that order. Omitted count means distinct size.
- Zero returns [] immediately. Negative or excessive counts panic. An impossible quorum resolves successfully to none, can win a race and bypasses catch.

## Compatibility and limits

Keep list await positional. Never silently replace a failed race by none. Extend the existing cancellation and admission graph walks to every input.
