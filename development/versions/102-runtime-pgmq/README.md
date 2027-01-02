# 102 — Adapt Lemline’s SmallRye PGMQ connector for atomic handoff

[Roadmap](../../ROADMAP.md#shared-message-driven-runtime) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation)

**Requires** 101

**Inventory** [HOST, SAVE, STEP, WORK](../../LANGUAGE.md)

## Scope

Implement the same delivery contract with PostgreSQL and PGMQ. Keep queue storage and coordination independently configurable even when both share one transaction.

Extract the connector and PGMQ client. Add transaction-bound SQL on the shared PostgreSQL connection for atomic handoff. Fence stale settlements by delivery attempt. Keep reactive pool work outside that transaction.

## Acceptance

Race two processes across visibility expiry. Roll back successor enqueue and verify the predecessor is recoverable. Lose commit confirmation, redeliver and observe one winning successor.

## Consumers and references

Exercise the shared runtime through the worker and embedded harness. Extend
[PgmqTransportTest](../../../relang-worker/src/test/java/com/relang/worker/PgmqTransportTest.java).

Use the [extraction plan](../099-runtime-boundary/extraction.md) and these pinned Lemline sources and fixtures.

- [PgmqConnector](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner-messaging-pgmq/src/main/kotlin/com/lemline/runner/messaging/pgmq/connector/PgmqConnector.kt)
- [PgmqClient](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner-messaging-pgmq/src/main/kotlin/com/lemline/runner/messaging/pgmq/PgmqClient.kt)
- [PgmqClientTest](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner-messaging-pgmq/src/test/kotlin/com/lemline/runner/messaging/pgmq/PgmqClientTest.kt)
