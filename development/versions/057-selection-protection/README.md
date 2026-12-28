# 057 — Protect a winning selection

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8`

[§6.8](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#68-selecting-from-a-list) · [§6.9](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#69-explicit-compensation)

**Requires** 051, 054

**Inventory** [JOIN, HANDLE, SAVE](../../LANGUAGE.md)

## Acceptance

- Let a quorum edge win an or. Preserve its direct identity and accepted order even when members are still pending.
- Exercise zero count, impossible quorum, shared candidates and a late success outside the selected prefix. Never compensate an identity the clarified rule protects.

## Compatibility and limits

Blocked on the protection boundary inside a winning earliest. Do not infer the protected set from the collected value.
