# 110 — Qualify reused infrastructure across four transports and both hosts

[Roadmap](../../ROADMAP.md#shared-message-driven-runtime) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation) · [§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§9.4](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#94-runtime-diagnostics)

**Requires** 109

**Inventory** [HOST, SAVE, STEP, WORK](../../LANGUAGE.md)

## Scope

Publish a reproducible recovery matrix for the shared loop. Use an embedded SQLite harness and independent distributed workers. Compare direct Core traces for identical committed event order.

Audit the extraction manifest and compare adapted Lemline contract tests with ReLang traces. Verify the shared module graph, MIT notices, dependency isolation and removal of duplicate infrastructure.

## Acceptance

Run the 088 parent, approval and timed provider case, fourth map reply and a sequential chain. Kill consumers at each durable boundary. Compare result, command IDs, attempts, receipts, outstanding work and coordination counts.

## Consumers and references

Exercise the shared runtime through the worker and embedded harness. Extend
[WorkerRecoveryTest](../../../relang-worker/src/test/java/com/relang/worker/WorkerRecoveryTest.java).

Use the [extraction plan](../099-runtime-boundary/extraction.md) and these pinned Lemline sources and fixtures.

- [MessageHandler](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner-common/src/main/kotlin/com/lemline/runner/common/messaging/MessageHandler.kt)
- [WithOutboxRepository](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner-common/src/main/kotlin/com/lemline/runner/common/repositories/with/WithOutboxRepository.kt)
