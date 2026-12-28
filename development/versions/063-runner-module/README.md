# 063 — Separate relang-runner module

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md) · [RFC 008](../../decisions/008-unified-execution.md)

**v0.1 specification** `3195b864788809ef6384afd13fcf26a0c424f2ac`

[§9.2](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation) · [§3.4](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#34-code-and-snapshot-compatibility) · [§3.5](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#35-execution-lifecycle-and-host-operations) · [§6.7](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#67-ownership-cancellation-and-observation) · [§9.1](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§9.3](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#93-policy-visibility) · [§9.4](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#94-runtime-diagnostics)

**Requires** 062

**Inventory** [WORK, STEP, HOST, SAVE](../../LANGUAGE.md)

Ship relang-runner as a Gradle module depending on relang-core. Switch the managed JVM host and CLI to the new module. Keep standalone and embedded entry points usable. No new provider or backend.

## Acceptance

Use the [queued programs and both reply orders](../../../conformance/events/queued/scenario.json).

- Run `1 + 2;` through the installed launcher and verify 3 with no provider call. Restart the queued worker in a fresh process and verify 705 with three logical dispatches.
- Reject a mismatched module or binding before sending a committed command. Preserve the store bytes. A stale writer can neither commit nor publish.
- Stop after recording an attempt and before acknowledging delivery. Reopen without blind resend. Cancel a blocked start, reopen and observe zero sends.

Keep the language surface at 012. Portable timers and signals remain in 040 and 041.
Use current-build recovery and reject invalid state before effects. No legacy upgrades.
