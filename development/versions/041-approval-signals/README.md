# 041 — Durable signals and approval deadlines

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76`

[§3.5](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#35-execution-lifecycle-and-host-operations) · [§6.6](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#66-signals) · [§6.5](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#65-timers-and-deadlines) · [§9.1](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries)

**Requires** 035, 040

**Inventory** [WORK, DATA, JOIN, STEP](../../LANGUAGE.md)

## Acceptance

- Enqueue a typed Approval before receive and acknowledge only after storage. Run the 24h approval workflow for approved, declined, escalated and both-failed outcomes.
- Retry the same ID after closure, reject conflicting reuse, unknown targets and new closed deliveries. Cancel the second receive before the next buffered match.

## Compatibility and limits

Keep channel FIFOs distinct and recheck eligibility across channels. Evolve the step event contract explicitly. Closing the owner releases the losing local wait.
