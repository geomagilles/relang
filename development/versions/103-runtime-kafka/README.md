# 103 — Reuse Lemline’s SmallRye Kafka integration for fenced handoff

[Roadmap](../../ROADMAP.md#shared-message-driven-runtime) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation)

**Requires** 101

**Inventory** [HOST, SAVE, STEP, WORK](../../LANGUAGE.md)

## Scope

Implement Kafka handoff for one execution key. Require atomic successor visibility and offset advancement for eligible chains. Preserve independent coordination storage with PostgreSQL.

Reuse Lemline channel configuration, dead-letter routing and shutdown handling with the SmallRye Kafka connector. Keep execution keys and offset ownership explicit.

## Acceptance

Kill a publisher during handoff, rebalance a partition with an unprocessed offset gap and replay a duplicate input under a different offset. No stale producer advances the execution or skips work.

## Consumers and references

Exercise the shared runtime through the worker and embedded harness. Extend
[KafkaTransportTest](../../../relang-worker/src/test/java/com/relang/worker/KafkaTransportTest.java).

Use the [extraction plan](../099-runtime-boundary/extraction.md) and these pinned Lemline sources and fixtures.

- [NamespaceDeadLetterQueue](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner/src/main/kotlin/com/lemline/runner/messaging/kafka/NamespaceDeadLetterQueue.kt)
- [WorkflowConsumerKafkaTest](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner/src/test/kotlin/com/lemline/runner/messaging/WorkflowConsumerKafkaTest.kt)
- [KafkaProducerShutdownTest](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner/src/test/kotlin/com/lemline/runner/messaging/kafka/KafkaProducerShutdownTest.kt)
