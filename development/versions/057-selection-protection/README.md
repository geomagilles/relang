# 057 — Protect a winning selection

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76`

[§6.8](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#68-selecting-from-a-list) · [§6.9](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#69-explicit-compensation)

**Requires** 051, 054

**Inventory** [JOIN, HANDLE, SAVE](../../LANGUAGE.md)

## Acceptance

- Let a quorum edge win an or. Preserve its direct identity and accepted order even when members are still pending.
- Exercise zero count, impossible quorum, shared candidates and a late success outside the selected prefix. Never compensate an identity the clarified rule protects.

## Compatibility and limits

Blocked on the protection boundary inside a winning earliest. Do not infer the protected set from the collected value.
