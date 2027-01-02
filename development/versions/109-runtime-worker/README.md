# 109 — Switch relang-worker to shared database and SmallRye components

[Roadmap](../../ROADMAP.md#shared-message-driven-runtime) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§9.3](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#93-policy-visibility) · [§9.4](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#94-runtime-diagnostics) · [§6.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#61-effect-boundary)

**Requires** 108

**Inventory** [HOST, SAVE, STEP, WORK](../../LANGUAGE.md)

## Scope

Wire relang-worker start, run and inspect to the shared host. Select transport separately from coordination. Configure local providers explicitly and keep raw relang-step available.

Wire the extracted modules into the installed worker. Migrate each production profile off the bespoke transport clients and remove duplicate code after parity. Use the same SQLite components in an embedded harness.

## Acceptance

Run the installed worker with SQLite, PGMQ, Kafka and RabbitMQ. Start with one process, continue on a different worker and inspect a parked execution. Verify local provider execution without a dedicated action consumer.

## Consumers and references

Exercise the shared runtime through the worker and embedded harness. Extend
[WorkerLauncherTest](../../../relang-worker/src/test/java/com/relang/worker/WorkerLauncherTest.java).

Use the [extraction plan](../099-runtime-boundary/extraction.md) and these pinned Lemline sources and fixtures.

- [WorkflowCommandHandler](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner/src/main/kotlin/com/lemline/runner/messaging/commands/WorkflowCommandHandler.kt)
- [WorkflowEventHandler](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner/src/main/kotlin/com/lemline/runner/messaging/events/WorkflowEventHandler.kt)
