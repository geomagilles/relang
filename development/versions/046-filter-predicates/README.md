# 046 — Filter and short-circuit traversals

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76`

[§5.2](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#52-inline-lambdas) · [§9.2](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation)

**Requires** 045

**Inventory** [LIST, FLOW, SAVE](../../LANGUAGE.md)

## Acceptance

- `[1, 2, 3].filter { it > 1 }` yields [2, 3]. Suspending find, any and all stop at the decisive input. Earlier queued work remains owned.
- Empty results are [], none, false and true respectively. Reject a non-Boolean predicate. Never create an effect for a skipped input.

## Compatibility and limits

Extend existing predicates to direct waits. Preserve order and the early-stop contract. Do not speculatively hoist actions.
