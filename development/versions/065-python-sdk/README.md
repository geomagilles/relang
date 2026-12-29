# 065 — relang-python SDK

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md) · [RFC 008](../../decisions/008-unified-execution.md)

**v0.1 specification** `3195b864788809ef6384afd13fcf26a0c424f2ac`

[§3.4](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#34-code-and-snapshot-compatibility) · [§3.5](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#35-execution-lifecycle-and-host-operations) · [§9.1](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§9.2](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation)

**Requires** 064

**Inventory** [WORK, STEP, HOST, SAVE](../../LANGUAGE.md)

Create one installable Python package in `relang-python/` with two public modules. `relang.core` lets external hosts drive individual steps. `relang.runner` manages workflows through the native runner, including file-backed recovery. Both use the same [librelang](../064-native-runner/README.md). Python handles value conversion, action registration and async execution. Keep the journal, delivery decisions and recovery protocol in the native library.

## Acceptance

- Install the wheel in a clean environment without a JDK or source checkout. Run both examples against the same library. Report missing or incompatible libraries before executing an action.
- With `relang.core`, load matching bytecode, supply one event at a time and restore a suspended state in a new Python process. Verify ordered commands, errors and the final result against the native core.
- With `relang.runner`, register an async echo action and run the [queued case](../../../conformance/events/queued/scenario.json) in both reply orders. Reopen the store in a fresh process and obtain 705. Compare identities and command counts with 064.
- Exercise action failure, cancellation, duplicate completion and a process exit after an action but before confirmation. Ensure the native runner retains uncertainty without blindly invoking the action again.
