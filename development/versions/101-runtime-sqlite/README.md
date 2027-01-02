# 101 — Commit message handoffs in the SQLite queue

[Roadmap](../../ROADMAP.md#shared-message-driven-runtime) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation)

**Requires** 100

**Inventory** [HOST, SAVE, STEP, WORK](../../LANGUAGE.md)

## Scope

Implement the shared consume, step, commit and acknowledge cycle for SQLite. Use a single borrowed connection for predecessor settlement and durable successor or terminal evidence. Include a deterministic echo fixture.

## Acceptance

Interrupt before commit, after commit and before confirmation. Reopen the file in another JVM. Exactly one logical successor or terminal outcome survives. A stale delivery cannot fork the execution.

## Consumers and references

Exercise the shared runtime through the worker and embedded harness. Extend
[SqliteTransportTest](../../../relang-worker/src/test/java/com/relang/worker/SqliteTransportTest.java).
Compare with Lemline's [SqliteQueue](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner-messaging-sqlite/src/main/kotlin/com/lemline/runner/messaging/sqlite/SqliteQueue.kt) under the
[reuse guidance](../076-worker-boundary/reuse.md).
