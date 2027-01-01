# 081 — Deliver events and commands through Kafka

[Roadmap](../../ROADMAP.md#worker-and-messaging) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation)

**Requires** 077, 078

**Inventory** [HOST, STEP](../../LANGUAGE.md)

## Scope

Provide Kafka delivery with execution keys, consumer groups, confirmed sends and restartable subscriptions. Use PostgreSQL for worker state in integration tests.

## Acceptance

Run the adapter suite against Kafka. Force a rebalance while an earlier offset remains unretained. A later success cannot commit past that gap. Redelivery preserves the event ID.

## Lemline reuse

Assess Lemline SmallRye configuration, NamespaceDeadLetterQueue, WorkflowConsumerKafkaTest and producer shutdown tests. Keep Kafka offsets outside workflow identity.

Apply the [shared worker constraints](../../ROADMAP.md#worker-and-messaging) to this increment.
