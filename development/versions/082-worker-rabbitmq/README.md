# 082 — Deliver events and commands through RabbitMQ

[Roadmap](../../ROADMAP.md#worker-and-messaging) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation)

**Requires** 077, 078

**Inventory** [HOST, STEP](../../LANGUAGE.md)

## Scope

Provide RabbitMQ delivery with durable topology, persistent messages, publisher confirms and manual acknowledgment. Use PostgreSQL for worker state in integration tests.

## Acceptance

Run the adapter suite against RabbitMQ. Drop a channel after durable receipt and before acknowledgment. A redelivery keeps its identity. An unroutable publish must remain pending.

## Lemline reuse

Assess RabbitTopologyBootstrap, RabbitConnectorShutdown and WorkflowConsumerRabbitMQTest. Reuse routing and topology validation where applicable.

Apply the [shared worker constraints](../../ROADMAP.md#worker-and-messaging) to this increment.
