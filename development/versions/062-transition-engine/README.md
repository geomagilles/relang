# 062 — Deterministic transition engine

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md) · [RFC 008](../../decisions/008-unified-execution.md)

**v0.1 specification** `3195b864788809ef6384afd13fcf26a0c424f2ac`

[§3.3](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#33-resume) · [§3.5](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#35-execution-lifecycle-and-host-operations) · [§6.7](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#67-ownership-cancellation-and-observation) · [§9.1](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§9.2](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation)

**Requires** 061

**Inventory** [WORK, STEP, HOST, SAVE](../../LANGUAGE.md)

Route StepProgram and DurableWorker through one core transition engine. Leave physical storage, publication and packaging with the existing hosts for this stage.

## Acceptance

Use the [queued programs and both reply orders](../../../conformance/events/queued/scenario.json).

- In both reply orders, submitting 5 before 7 may resolve the second handle without advancing the first await. Only the reply for 7 creates the command for 700. Resume after restart and return 705.
- Replay the same input from the same immutable prior state with a different process clock. Require identical state, identity and command order. Reapplying a committed reply to the resulting state emits nothing.
- Reject a conflicting reply. Fire a timer early or match a non-head signal and verify no premature wake-up. Cancellation fences new sends. A late reply preserves the terminal result.

Keep the language surface at 012. Portable timers and signals remain in 040 and 041.
Use current-build recovery and reject invalid state before effects. No legacy upgrades.
