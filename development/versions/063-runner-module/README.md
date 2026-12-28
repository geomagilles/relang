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

Follow the [managed journal amendment](../../decisions/008-unified-execution.md#managed-journal-amendment-for-063).

- Persist one event with its source ID, event ID, payload, receipt time and first emission time in `<checkpoint>.inbox` before evaluation. Kill the process on either side of every durable write. Recover an event received at 13:30 UTC and emitted at 14:00 UTC after restarting at 16:00 UTC with its original 15:00 deadline before and after commit. Verify one consumption and no premature send.
- Crash between checkpoint replacement and journal finalization for revalidation, cancellation, dispatch intent and late evidence. Recover the exact prepared action, preserving retained input identity or retiring it on cancellation. Reject corrupt and unrelated revision/digest pairs without changing either file.
- Race two writers, reject execution ID reassignment after closure, and preserve namespace and per-command keys through failover, partial acknowledgment and retries. Check duplicate, conflicting and explicitly corrected replies. Verify provider deduplication and uncertainty without it.

Keep the language surface at 012. Portable timers and signals remain in 040 and 041.
Use current-build recovery and reject invalid state before effects. No legacy upgrades.
