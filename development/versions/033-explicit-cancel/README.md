# 033 — Explicit cancellation and owner closure

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a`

[§3.5](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#35-execution-lifecycle-and-host-operations) · [§6.7](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#67-ownership-cancellation-and-observation) · [§9.2](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation) · [Failure §4.1](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-failures-proposal.md#41-leaf-failure-creation) · [§9.4](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#94-runtime-diagnostics)

**Requires** 031

**Inventory** [WORK, HANDLE, HOST, SAVE](../../LANGUAGE.md)

## Acceptance

- Repeated `tasks.cancel()` visits each reachable pending primitive once, even through a resolved graph. Withdraw an unsent local receive before the next event.
- A request alone cannot turn an uncertain send into failure. Completed owners release local waits and can leave committed work running. Other terminal outcomes suppress new sends.

## Compatibility and limits

Preserve identities, bindings, policy budgets, deadlines, reservations and evidence of surviving work until resolved. Never recreate released local waits. Migrate sibling cancellation in 034 and 035.
