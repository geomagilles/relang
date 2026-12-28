# 046 — Filter and short-circuit traversals

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8`

[§5.2](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#52-inline-lambdas) · [§9.2](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation)

**Requires** 045

**Inventory** [LIST, FLOW, SAVE](../../LANGUAGE.md)

## Acceptance

- `[1, 2, 3].filter { it > 1 }` yields [2, 3]. Suspending find, any and all stop at the decisive input. Earlier queued work remains owned.
- Empty results are [], none, false and true respectively. Reject a non-Boolean predicate. Never create an effect for a skipped input.

## Compatibility and limits

Extend existing predicates to direct waits. Preserve order and the early-stop contract. Do not speculatively hoist actions.
