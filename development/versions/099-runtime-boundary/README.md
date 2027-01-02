# 099 — Extract the shared execution loop and Lemline database layer

[Roadmap](../../ROADMAP.md#shared-message-driven-runtime) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§6.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#61-effect-boundary)

**Requires** 088, 049

**Inventory** [HOST, SAVE, STEP, WORK](../../LANGUAGE.md)

## Scope

Move dispatch decisions around one Core step into a shared JVM runtime. Keep the existing worker operational through adapters. Separate the queue, coordination store, clock, module lookup and local runner interfaces.

Extract the database module under MIT, including connection borrowing, transaction ownership, dialects, bindings, migration locking and repository operations. Separate framework wiring from the reusable implementation. Make WorkerDatabase delegate to that module and retain ReLang schema checks.

## Acceptance

Drive the same scripted inputs through the existing worker entry point and an embedded test host. Compare event order, committed intents and terminal state across restart.

## Consumers and references

Exercise the shared runtime through the worker and embedded harness. Extend
[WorkerLoopTest](../../../relang-worker/src/test/java/com/relang/worker/WorkerLoopTest.java).

Use the [extraction plan](../099-runtime-boundary/extraction.md) and these pinned Lemline sources and fixtures.

- [DatabaseConfig](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner-common/src/main/kotlin/com/lemline/runner/common/config/DatabaseConfig.kt)
- [DatabaseType](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner-common/src/main/kotlin/com/lemline/runner/common/config/DatabaseType.kt)
- [DatabaseManager](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner/src/main/kotlin/com/lemline/runner/config/DatabaseManager.kt)
- [MigrationManager](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner-common/src/main/kotlin/com/lemline/runner/common/config/MigrationManager.kt)
- [DatabaseMigration](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner/src/main/kotlin/com/lemline/runner/config/DatabaseMigration.kt)
- [SQLiteMigrationLock](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner-common/src/main/kotlin/com/lemline/runner/common/config/SQLiteMigrationLock.kt)
- [ColumnBindings](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner-common/src/main/kotlin/com/lemline/runner/common/repositories/helpers/ColumnBindings.kt)
- [CrudRepository](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner-common/src/main/kotlin/com/lemline/runner/common/repositories/ops/CrudRepository.kt)
