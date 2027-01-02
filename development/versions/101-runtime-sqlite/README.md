# 101 — Adapt Lemline’s SmallRye SQLite connector for atomic handoff

[Roadmap](../../ROADMAP.md#shared-message-driven-runtime) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation)

**Requires** 100

**Inventory** [HOST, SAVE, STEP, WORK](../../LANGUAGE.md)

## Scope

Implement the shared consume, step, commit and acknowledge cycle for SQLite. Use a single borrowed connection for predecessor settlement and durable successor or terminal evidence. Include a deterministic echo fixture.

Extract the connector and queue implementation. Add enqueue and fenced settlement on the caller’s connection from 099. Share the same queue code and SmallRye channel lifecycle between embedded and distributed hosts.

## Acceptance

Interrupt before commit, after commit and before confirmation. Reopen the file in another JVM. Exactly one logical successor or terminal outcome survives. A stale delivery cannot fork the execution.

## Consumers and references

Exercise the shared runtime through the worker and embedded harness. Extend
[SqliteTransportTest](../../../relang-worker/src/test/java/com/relang/worker/SqliteTransportTest.java).

Use the [extraction plan](../099-runtime-boundary/extraction.md) and these pinned Lemline sources and fixtures.

- [SqliteConnector](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner-messaging-sqlite/src/main/kotlin/com/lemline/runner/messaging/sqlite/connector/SqliteConnector.kt)
- [SqliteQueue](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner-messaging-sqlite/src/main/kotlin/com/lemline/runner/messaging/sqlite/SqliteQueue.kt)
- [SqliteMetadata](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner-messaging-sqlite/src/main/kotlin/com/lemline/runner/messaging/sqlite/connector/SqliteMetadata.kt)
- [SqliteConnectorTest](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner-messaging-sqlite/src/test/kotlin/com/lemline/runner/messaging/sqlite/SqliteConnectorTest.kt)
- [SqliteProcessesTest](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner-messaging-sqlite/src/test/kotlin/com/lemline/runner/messaging/sqlite/SqliteProcessesTest.kt)
