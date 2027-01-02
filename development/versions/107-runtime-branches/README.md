# 107 — Reuse Lemline fork repositories for distributed joins and limits

[Roadmap](../../ROADMAP.md#shared-message-driven-runtime) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§6.4](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#64-composition) · [§6.10](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#610-limiting-action-dispatch) · [§9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation)

**Requires** 105, 049

**Inventory** [HOST, SAVE, STEP, WORK](../../LANGUAGE.md)

## Scope

Split independent work into correlated branch messages when distribution is justified. Retain a single authoritative owner of the suspended graph, shared slots and winner decisions.

Extract fork and branch persistence and adapt it to ReLang winner and limit semantics. Reuse shared transactions and SmallRye fan-out delivery.

## Acceptance

Deliver two branches out of order under an overlapping limit. Replay the winning reply, crash the join owner and restore. Verify a single parent continuation, correct input order and no over-admission.

## Consumers and references

Exercise the shared runtime through the worker and embedded harness. Extend
[WorkerCompetitionTest](../../../relang-worker/src/test/java/com/relang/worker/WorkerCompetitionTest.java).

Use the [extraction plan](../099-runtime-boundary/extraction.md) and these pinned Lemline sources and fixtures.

- [ForkRepository](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner-forks/src/main/kotlin/com/lemline/runner/forks/ForkRepository.kt)
- [ForkBranchRepository](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner-forks/src/main/kotlin/com/lemline/runner/forks/ForkBranchRepository.kt)
