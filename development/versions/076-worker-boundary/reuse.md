# Lemline reuse assessment

Reviewed [Lemline 5164144](https://github.com/lemline/lemline/tree/5164144630c6494f16c072b6743a430a709db23e)
against the [076 scope](README.md) and ReLang's [execution decision](../../decisions/008-unified-execution.md).
This is a source review. It establishes no database, broker or native runtime results.

## What to share

Prefer a common implementation for database and delivery primitives. Keep the ReLang event,
checkpoint and provider contracts in ReLang. Lemline's runner spans both worker coordination and
activity execution. Its workflow instance messages cannot serve as ReLang execution state.

Lemline's [license](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/LICENSE.md)
declares BUSL-1.1 and ReLang's [license](../../../LICENSE) declares MIT. No Lemline source,
fixtures or binaries are imported in 076. Before sharing implementation, record the rights
holder's permission or identify a separately published component with suitable terms.
Otherwise use independent implementations against the underlying database and transport APIs.
The test names below identify behaviors to reproduce with ReLang fixtures.

Lemline's version catalog selects Kotlin 2.4.21 and Quarkus 3.40.1.2. Its connectors use
coroutines, SmallRye Reactive Messaging and framework lifecycle hooks. Keep the worker API
usable from plain Java. Prefer a Java interface accepting a caller-owned JDBC connection for
shared SQL. Isolate reactive bridges and dependencies in transport adapters. Do not add a
Quarkus application lifecycle to Core or assume Quarkus native configuration applies to
ReLang's standalone images. Check classpaths, resources and driver discovery on the final
native candidate for included components. Record JVM-only adapters explicitly.

## Persistence and messaging

| Consumer | Lemline source and decision | Required ReLang check |
| --- | --- | --- |
| 077 | Extract the connection and transaction pattern from `lemline-runner-common`'s `DatabaseConfig`. Its methods accept an existing connection. Adapt `MigrationManager`, column bindings and dialect helpers to worker-owned schemas. | A repository called inside a transaction cannot commit or close it. Race revisions on both engines and roll back all writes together. |
| 078 | Use `MessageSubscriber`, `MessageHandler` and the emitters as adapter references. Exclude `InstanceMessageCodec` and Lemline namespace payloads. | Keep delivery attempts, stable event IDs and operation IDs distinct. Exercise lost acknowledgments and conflicting duplicates. |
| 079 | `lemline-runner-messaging-sqlite`'s `SqliteQueue.publish` borrows its own connection. Extract enqueue on a supplied connection. Preserve the lease ID check on settlement. | Reproduce `SqliteConnectorTest` and `SqliteProcessesTest` cases for rollback, process death, reclaim and stale acknowledgment. |
| 080 | `lemline-runner-messaging-pgmq`'s `PgmqClient` sends through a reactive pool. Bind PGMQ SQL to the checkpoint transaction or publish via the outbox. Its delete by message ID alone cannot distinguish stale deliveries. | Extend the `PgmqClientTest` scenarios with a lost lease and a later consumer. Fence settlement and preserve durable receipt across redelivery. |
| 081 | Assess the Kafka connector configuration and `NamespaceDeadLetterQueue` in `lemline-runner`. Retain partition-aware shutdown and error handling. | Adapt `WorkflowConsumerKafkaTest` and `KafkaProducerShutdownTest` scenarios. Rebalance with a gap in durably accepted offsets. |
| 082 | Adapt `RabbitTopologyBootstrap` and `RabbitConnectorShutdown` to ReLang destinations. | Use `WorkflowConsumerRabbitMQTest` and `RabbitTopologyBootstrapTest` scenarios. Exercise unroutable sends, lost confirms and channel loss before acknowledgment. |
| 083 | Separate `AbstractOutbox` batch claiming and retry bookkeeping from `WithInstanceMessage` and `CommandEmitter`. Keep cleanup behind durable completion. | Commit the consumed event, checkpoint and ordered intents together. Relay only committed intents. Crash after publication and deduplicate by stable identity. |

## Scheduling and action execution

- **084** — Adapt due-time queries from `WaitRepository` and polling from `AbstractScheduledTask`.
  Preserve the original deadline and emit an explicit timer event. Reopening storage never fires it.
- **085** — `lemline-core`'s `CallHttpProcessor` evaluates workflow expressions and builds a
  `CallHttpStarted` event. The actual Ktor request is in `lemline-runner`'s
  `DefaultActivityExecutor.executeHttp`. Consider sharing a client boundary there. Exclude workflow
  expression evaluation, authentication and redirect defaults from the worker. Use
  `DefaultActivityExecutorHttpTest` scenarios to test ReLang's own request validation, typed status
  failures and uncertain replies. The action runner performs I/O outside the state transaction.
  Adapt `RetryRepository` for scheduling only. Broker redelivery never authorizes a fresh provider
  attempt. Retain the command key and reconcile uncertain effects under the
  [runner contract](../../../relang-runner/README.md).
- **086** — Adapt `ParentRepository` correlation. Keep a separate child checkpoint and serialize
  cancellation with creation under the spawn operation ID. A fork join cannot replace a child report.
- **087** — Adapt `ListenerRepository` lookup and cleanup. Keep durable acceptance and Core matching
  separate. Preserve accepted order and receipts across cancellation and restart.
- **088** — Use the repository test bases for waits, retries, parents and listeners as a checklist
  across SQLite and PostgreSQL. Repeat shutdown and recovery scenarios with each transport.
  Compare results against the same committed event order on the direct JVM path.
