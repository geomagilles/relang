# 046 — Filter and short-circuit traversals

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5`

[§5.2](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-spec-v0.1-canonique.md#52-inline-lambdas) · [§9.2](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation)

**Requires** 045

**Inventory** [LIST, FLOW, SAVE](../../LANGUAGE.md)

## Acceptance

- `[1, 2, 3].filter { it > 1 }` yields [2, 3]. Suspending find, any and all stop at the decisive input. Earlier queued work remains owned.
- Empty results are [], none, false and true respectively. Reject a non-Boolean predicate. Never create an effect for a skipped input.

## Compatibility and limits

Extend existing predicates to direct waits. Preserve order and the early-stop contract. Do not speculatively hoist actions.
