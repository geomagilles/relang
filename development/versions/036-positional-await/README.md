# 036 — Collect a list by input position

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76`

[§6.1](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#61-effect-boundary) · [§6.2](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#62-wait-await-and-propagation) · [§9.2](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation)

**Requires** 032

**Inventory** [LIST, HANDLE, FAIL, STEP](../../LANGUAGE.md)

## Acceptance

- `await [a, a, b]` yields three outcomes even when b fails first. Only two requests are created. Failures and cancellations remain in their positions.
- A typed empty list resolves to `[]` immediately. No outer failure or recursive collection of handles inside successful business data.

## Compatibility and limits

Widen mixed successes and visible sources independently. Any hidden source hides the merged source. Preserve original aliases, registrations and identities. Require unwrapping optional handles first.
