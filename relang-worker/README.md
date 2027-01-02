# ReLang worker

The JVM adapter runs a compiled step program behind an application-owned
event loop. Load the module with `com.relang.worker.WorkerEngine.load(bytes)`.
Use `validate(StepState)` when reopening a checkpoint. Call `step(StepRequest)`
once per event and handle the entire `StepResponse`. The application
controls delivery and recovery and can use the database store below for
atomic writes and input deduplication.

See the [JVM worker reference](../relang-docs/topics/reference-worker.md),
[step messages](../relang-core/src/main/proto/step.proto) and
[checked byte count trace](../relang-docs/examples/step/byte-count.re).

## Queue listener

Install with `./gradlew :relang-worker:installDist`. Use
`relang-worker start` to publish a start, `relang-worker run` to
listen and `relang-worker inspect` to read a committed revision.
See [commands and backend configuration](../relang-docs/topics/reference-worker.md#queue-worker-command).
Use `relang` for one managed script or `relang-step` for a single Core request.

## Choosing an entry point

| Use case | Entry point |
| --- | --- |
| Database-backed signals, children, timers and actions | [WorkerLoop](../relang-docs/topics/reference-worker.md#running-the-worker-loop) |
| Java host with explicit events | `WorkerEngine` over Core's `StepProgram` |
| File-backed JVM execution and CLI | [DurableWorker and the launcher](../relang-runner/README.md) |
| Native embedding | [Shared library](../relang-native/README.md#shared-library) |
| Python | [Module for direct steps or Runner for managed execution](../relang-docs/topics/reference-python.md) |

Keep compiled step state separate from managed snapshots. Core owns the
transition rules. The application routes committed work to handlers.

## Worker loop

After `db.migrate()`, create a `WorkerLoop(db, module)` with one trusted
compiled module per deployment. The loop uses [schema 5](../development/decisions/038-worker-signals.md).
The host polls the event destination
and calls `receive` for durable admission. Call `advance` to commit at
most one explicit event with its checkpoint and outgoing intents.
Call `relay` to publish one pending external action outside the transaction.

Use `WorkerLoop.echo` to produce a deterministic reply and send that
reply back through the event destination. Keep the same message IDs
on retries. See [the complete exchange](../relang-docs/topics/reference-worker.md#following-an-echo-request)
and [RFC 034](../development/decisions/034-worker-transitions.md).

### Signals

Deliver a `SignalAccepted` request through `WorkerLoop.event` and
`receive`. Wait for the acceptance commit through `advance` before
acknowledging the sender. Recover the original receipt with
`loop.signalReceipt(executionId, signalId)`.

Call `loop.enqueueMatch(executionId, nowMillis)` to queue a match and
`advance` again to apply it. Scan `pendingExecutions()` after restart.
See [early approval and replay](../relang-docs/topics/reference-worker.md#accepting-an-early-signal).

### Child executions

Reserve version 3 UUIDs for children. The committed spawn operation ID
identifies the child. Call `loop.children().poll(parent, nowMillis)` to
create a deferred child or queue a report from its saved outcome.
Use `pendingExecutions()` and `advance` to process each execution's inbox.
Keep child creation local to the database worker and out of the action
relay.

To set child deadlines, pass a list of `ChildTimeout` values as the
fifth argument to `WorkerLoop(db, module, 0, List.of(), childPolicies)`.
See [child creation and recovery](../relang-docs/topics/reference-worker.md#running-a-child-execution)
and [cancellation and deadlines](../relang-docs/topics/reference-worker.md#canceling-a-child-and-setting-a-deadline).

### Linked actions

The loop uses the [JVM action runner](../relang-runner/README.md#database-worker-providers)
for linked payments and HTTP GET. Pass deployment overrides as a list
of `ActionTimeout` values to `WorkerLoop(db, module, echoTimeoutMillis, policies)`.
All workers must agree on the module and policies.

Call `loop.actions().receive(delivery, nowMillis)` for command admission
and `loop.actions().run(executionId, provider, System::currentTimeMillis)` for one send
or reconciliation. Use `advance` to consume the local outcome. Keep
reconciling uncertain attempts across restart before authorizing a retry.
See [linked actions](../relang-docs/topics/reference-worker.md#running-linked-actions)
and [RFC 036](../development/decisions/036-worker-actions.md).

### Timers and deadlines

Call `loop.enqueueDue(observedAtMillis, limit)` to queue at most one due
event per execution per scan. Use `pendingExecutions()` and `advance`
to process the inbox, then scan again. Reopening the database never
fires a timer. An external scheduler can also supply `TimerFired`
through `receive`.

Use `WorkerLoop(db, module, echoTimeoutMillis)` to configure deadlines for
echo commands. The local scheduler queues a separate `Tick` for deadlines.
See [the restart example](../relang-docs/topics/reference-worker.md#scheduling-timers)
and [RFC 035](../development/decisions/035-worker-timers.md).

## Database store

Supply a SQLite or PostgreSQL JDBC data source to `WorkerDatabase`,
run `migrate()` and create a `WorkerStore`. Store the module, step
state, consumed input, evidence and outgoing intents in one transaction.
Use the same connection for any related writes. Wait for commit before
performing external work. See the [database reference](../relang-docs/topics/reference-worker.md#storing-a-step-in-sqlite-or-postgresql)
and [schema contract](../development/decisions/028-worker-storage.md).

For a standalone terminal panic use `closePanic` with the prior admitted
position. For receipts on a previously closed execution use `settleClosed`.
Save the resulting state as described in
[Committing terminal evidence](../relang-docs/topics/reference-worker.md#committing-terminal-evidence).

## Messaging

Use `Transport` to publish encoded `Envelope` frames and poll deliveries.
Use `Handoff.receive` with a durable application sink for acceptance and
quarantine. Preserve message identity across retries and use the operation
ID to correlate a command with its reply. The host still owns the event loop.

`MemoryTransport` exercises redelivery and stale acknowledgments within a
process. Its capacity bounds outstanding deliveries only. For the wire
format see [RFC 029](../development/decisions/029-delivery-envelope.md).
For delivery order and failure handling see the
[transport reference](../relang-docs/topics/reference-worker.md#delivering-events-and-commands).

## Embedded SQLite queue

Use `SqliteTransport` with a migrated file-backed `WorkerDatabase`.
Give events and commands separate queue names. To commit state and queue
work together, call `store.commit(connection, change)` inside
`database.transaction` and enqueue only on `true` using the same
connection. Set the earliest delivery time in UTC epoch milliseconds.

Closing a consumer leaves its outstanding claims hidden until their
visibility deadlines. Reopen the same file and queue to recover them.
See [SQLite delivery and recovery](../relang-docs/topics/reference-worker.md#running-a-local-sqlite-queue)
and [RFC 030](../development/decisions/030-sqlite-queue.md).

## PostgreSQL queue

Use a migrated PostgreSQL 17 worker database with PGMQ 1.8.1. Have the
administrator run `CREATE EXTENSION pgmq VERSION '1.8.1'` once in that
database. Construct `PgmqTransport(db, queue, visibility, capacity)` with
a dedicated queue name per deployment and destination. The `pgmq` schema
is shared across worker schemas. Visibility uses whole seconds.

Call `enqueue(connection, executionId, frame)` on the transaction's
connection only after `store.commit(connection, change)` returns `true`.
See [PGMQ setup and recovery](../relang-docs/topics/reference-worker.md#running-a-postgresql-queue-with-pgmq)
and [RFC 031](../development/decisions/031-pgmq-delivery.md).

## Kafka

Use `KafkaTransport(bootstrap, topic, group, capacity)` on a trusted
plaintext network. Precreate separate, non-compacted event and
command topics and use a stable consumer group per destination. Kafka publication runs after
the database commit. Preserve the original frame for retries.

Poll regularly, even at capacity. Acknowledged records behind an unsettled
offset still count toward capacity in that partition. See
[Kafka delivery and recovery](../relang-docs/topics/reference-worker.md#delivering-through-kafka)
and [RFC 032](../development/decisions/032-kafka-delivery.md).

## RabbitMQ

Create a `RabbitTransport(uri, queue, capacity)` per destination. It
declares durable quorum queues for the destination and its `.dead`
queue. Capacity sets the prefetch limit. Publish after the database
commit and keep the intent pending until routing and confirmation
succeed. Close and recreate the transport after an I/O failure.

The twelfth explicit retry routes the frame to `.dead`. Monitor that
queue separately from the durable quarantine for malformed envelopes.
See [RabbitMQ setup and recovery](../relang-docs/topics/reference-worker.md#delivering-through-rabbitmq)
and [RFC 033](../development/decisions/033-rabbit-delivery.md).

## Action admission

The [dispatch limit example](../relang-docs/examples/step/dispatch-limit.re)
creates three handles and admits two actions. Publish only admitted work.
A free slot can admit a queued action after restart or successful closure.
An uncertain attempt still owns its slot. See the [recovery contract](../development/decisions/039-dispatch-limits.md).

## Reproducing worker recovery

Run from the repository root with a working Docker CLI and daemon.
The fixtures create temporary databases and publish container ports on
loopback. All PostgreSQL profiles use PostgreSQL JDBC 42.7.13.

| Transport | Worker database | Queue or broker | Messaging client |
| --- | --- | --- | --- |
| SQLite | `worker.db` | Same file | Xerial SQLite JDBC 3.54.1.0 |
| PGMQ | `ghcr.io/pgmq/pg17-pgmq:v1.8.1` | PGMQ 1.8.1 in PostgreSQL 17 | PostgreSQL JDBC 42.7.13 |
| Kafka | `postgres:17` | `apache/kafka:4.1.1` | kafka-clients 4.1.1 |
| RabbitMQ | `postgres:17` | `rabbitmq:4.2.3` | amqp-client 5.25.0 |

Run the recovery cases across the four profiles.

```bash
./gradlew :relang-worker:test \
  --tests '*WorkerRecoveryTest' \
  --tests '*WorkerCompetitionTest' \
  --tests '*WorkerMapRecoveryTest' --rerun-tasks
```

The combined case follows a parent that spawns a child, waits for a
typed approval and calls a linked provider with a deadline. Compare
the recovered result, command IDs, receipts and surviving work with
direct JVM steps in the same committed event order. The map case
redelivers the fourth reply after restart. Check that the first three
results survive and the fourth updates the shared total once.

Run `./gradlew :relang-worker:test --rerun-tasks` for the full worker
suite, including the individual transport tests. The `postgres:17` tag
can change patch versions. Compare your images with the
[observed server versions and digests](../development/versions/088-worker-recovery/verification.md#recovery-matrix).
These single-node fixtures cannot establish production availability,
replication safety or throughput. See [restart requirements](../relang-docs/topics/reference-worker.md#restarting-after-interruption).
