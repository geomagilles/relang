# 057 — Protect a winning selection

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a`

[§6.8](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#68-selecting-from-a-list) · [§6.9](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#69-explicit-compensation)

**Requires** 051, 054

**Inventory** [JOIN, HANDLE, SAVE](../../LANGUAGE.md)

## Acceptance

- Let a quorum edge win an or. Preserve its direct identity and accepted order even when members are still pending.
- Exercise zero count, impossible quorum, shared candidates and a late success outside the selected prefix. Never compensate an identity the clarified rule protects.

## Compatibility and limits

Blocked on the protection boundary inside a winning earliest. Do not infer the protected set from the collected value.
