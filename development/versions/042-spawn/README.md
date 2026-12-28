# 042 — Spawn an isolated named child

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `3195b864788809ef6384afd13fcf26a0c424f2ac`

[§5.1](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#51-named-functions) · [§6.7](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#67-ownership-cancellation-and-observation) · [§9.2](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation) · [Failure §4.4](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-failures-proposal.md#44-propagation-across-spawn-boundary-spawn-f) · [Failure §4.7](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-failures-proposal.md#47-summary-inline-vs-distributed)

**Requires** 038

**Inventory** [CALL, WORK, FAIL, HOST](../../LANGUAGE.md)

## Acceptance

- Commit the parent profile with the spawn intent. Inherit it on delayed creation. Block the open owner on oversized child outcomes and retain the evidence.
- `spawn f(x)` captures x now. Start or find exactly one child by parent ID and ordinal. Parent and child have distinct continuations and the child sees its parent ID.
- Reject a lambda or handle-bearing input or result. Preserve the child cause in FunctionFailed, panic ID in FunctionPanicked and cancellation in FunctionCanceled.

## Compatibility and limits

Resolve FunctionCanceled without a child only after durably proving absence and fencing all creators. If creation won, cancel the child. If uncertain, reconcile without creating a replacement.
