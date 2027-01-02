# 104 — Reuse Lemline’s SmallRye RabbitMQ integration for confirmed delivery

[Roadmap](../../ROADMAP.md#shared-message-driven-runtime) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation)

**Requires** 101

**Inventory** [HOST, SAVE, STEP, WORK](../../LANGUAGE.md)

## Scope

Use durable continuation publication with routing checks and manual acknowledgments. Specify where RabbitMQ requires supplemental deduplication or ownership evidence.

Extract topology bootstrap and lifecycle handling alongside the SmallRye RabbitMQ connector. Map acknowledgements, returns and confirms to shared settlement and relay semantics.

## Acceptance

Inject an unroutable publication, lost confirm, lost acknowledgment and overlapping consumer recovery. Deliver both copies of a successor. Only one logical transition may win.

## Consumers and references

Exercise the shared runtime through the worker and embedded harness. Extend
[RabbitTransportTest](../../../relang-worker/src/test/java/com/relang/worker/RabbitTransportTest.java).

Use the [extraction plan](../099-runtime-boundary/extraction.md) and these pinned Lemline sources and fixtures.

- [RabbitTopologyBootstrap](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner/src/main/kotlin/com/lemline/runner/messaging/rabbitmq/RabbitTopologyBootstrap.kt)
- [RabbitConnectorShutdown](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner/src/main/kotlin/com/lemline/runner/messaging/rabbitmq/RabbitConnectorShutdown.kt)
- [WorkflowConsumerRabbitMQTest](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner/src/test/kotlin/com/lemline/runner/messaging/WorkflowConsumerRabbitMQTest.kt)
- [RabbitConnectorShutdownTest](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner/src/test/kotlin/com/lemline/runner/messaging/rabbitmq/RabbitConnectorShutdownTest.kt)
