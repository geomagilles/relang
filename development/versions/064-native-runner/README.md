# 064 — Core and runner in one librelang

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md) · [RFC 009](../../decisions/009-native-runner.md) · [RFC 008](../../decisions/008-unified-execution.md)

**v0.1 specification** `3195b864788809ef6384afd13fcf26a0c424f2ac`

[§3.4](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#34-code-and-snapshot-compatibility) · [§3.5](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#35-execution-lifecycle-and-host-operations) · [§9.1](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§9.2](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation)

**Requires** 066

**Inventory** [WORK, STEP, HOST, SAVE](../../LANGUAGE.md)

Build one native shared library per supported platform. Keep the existing step API usable independently and expose the managed runner from 063 through a separate set of C functions in the same binary. The library links both modules. Core remains independent of the runner.

Use the managed file store first. The runner owns event commits, scheduling, recovery and delivery tracking. Hosts poll for work, invoke their own actions and report outcomes. Keep the [RFC 008 commit rules](../../decisions/008-unified-execution.md#commit-and-recovery). New backends and language features are outside this increment.

## Acceptance

- Load one library from a C program without a JVM installation. Exercise both APIs in one process. A core-only call needs no store and creates no journal.
- Run the [queued case](../../../conformance/events/queued/scenario.json) in both reply orders. Compare each API with its JVM counterpart. Restart after the first reply and obtain 705 with three logical dispatches.
- Return work to the caller only after recording the attempt. Kill the host before commit, after commit and after polling but before acknowledgement. Reopen with the original identities. Preserve uncertain delivery until reconciliation or a safe retry. Reject stale writers and conflicting replies.
- Reject incompatible builds, invalid handles and malformed requests before effects. Closing a runner releases its resources without invalidating unrelated core handles.
