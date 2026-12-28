# 012 — Execution identity and host lifecycle

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `3195b864788809ef6384afd13fcf26a0c424f2ac`

[§3.2](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#32-execution-state) · [§3.5](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#35-execution-lifecycle-and-host-operations) · [§6.7](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#67-ownership-cancellation-and-observation) · [§9.4](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#94-runtime-diagnostics)

**Requires** 011

**Inventory** [HOST, WORK, STEP, SAVE](../../LANGUAGE.md)

## Acceptance

- Expose every suspension reason even with no wait ID. Preserve the durable start record when the first transition is blocked.
- Start by module, function and checked arguments. Read `self.id`, absent root `self.parentId` and stable UTC `self.createdAt`. Describe version, suspension reason and wait IDs.
- Reject unknown targets. Resume a pending wait without progress. Repeated cancellation and a competing completion leave one immutable terminal result.

## Compatibility and limits

Retain CLI exit codes and explicit host capability errors. Extend the lifecycle with panic, typed failure, signal and child events in their owning slices.
