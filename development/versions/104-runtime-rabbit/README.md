# 104 — Recover RabbitMQ deliveries across lost confirmations

[Roadmap](../../ROADMAP.md#shared-message-driven-runtime) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation)

**Requires** 101

**Inventory** [HOST, SAVE, STEP, WORK](../../LANGUAGE.md)

## Scope

Use durable continuation publication with routing checks and manual acknowledgments. Specify where RabbitMQ requires supplemental deduplication or ownership evidence.

## Acceptance

Inject an unroutable publication, lost confirm, lost acknowledgment and overlapping consumer recovery. Deliver both copies of a successor. Only one logical transition may win.

## Consumers and references

Exercise the shared runtime through the worker and embedded harness. Extend
[RabbitTransportTest](../../../relang-worker/src/test/java/com/relang/worker/RabbitTransportTest.java).
Compare with Lemline's [WorkflowConsumerRabbitMQTest](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner/src/test/kotlin/com/lemline/runner/messaging/WorkflowConsumerRabbitMQTest.kt) under the
[reuse guidance](../076-worker-boundary/reuse.md).
