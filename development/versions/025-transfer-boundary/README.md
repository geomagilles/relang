# 025 — Recursive transfer checks

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8`

[§4.6](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#46-durability-and-transfer) · [§3.2](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#32-execution-state)

**Requires** 011, 021

**Inventory** [TYPES, STEP, SAVE, HOST](../../LANGUAGE.md)

## Acceptance

- Round-trip nested transferable records and lists. A local checkpoint preserves repeated references to the original handle in a product.
- Reject an empty handle list, an inactive handle alternative, a closure, a foreign reference or forged host payload before dispatch or state replacement.

## Compatibility and limits

Distinguish local snapshots from messages. [RFC 013](../../decisions/013-transfer-contract.md) records the compiled result
contract. A named argument of type `[Batch]` must match each field, so
`prices: [Float]` rejects an integer in the list. A managed local result can
describe a handle. External transfers cannot carry it. Dynamic request and
dispatch replies lack a fixed scalar type and still check declared records. Apply this boundary to signals, actions and children as each arrives.
