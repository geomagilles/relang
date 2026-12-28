# 041 — Durable signals and approval deadlines

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `3195b864788809ef6384afd13fcf26a0c424f2ac`

[§3.5](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#35-execution-lifecycle-and-host-operations) · [§6.6](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#66-signals) · [§6.5](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#65-timers-and-deadlines) · [§9.1](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries)

**Requires** 038

**Inventory** [WORK, DATA, JOIN, STEP](../../LANGUAGE.md)

## Acceptance

- Apply the receiver's [pinned budget (§9.3)](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#93-policy-visibility) before signal admission. Reject over-budget fields with a located host diagnostic. Leave the queue, wait, execution state and signal ID untouched.

- Enqueue a typed Approval before receive and acknowledge only after storage. Run the 24h approval workflow for approved, declined, escalated and both-failed outcomes.
- Retry the same ID after closure, reject conflicting reuse, unknown targets and new closed deliveries. Cancel the second receive before the next buffered match.

## Compatibility and limits

Keep channel FIFOs distinct and recheck eligibility across channels. Evolve the step event contract explicitly. Closing the owner releases the losing local wait.
