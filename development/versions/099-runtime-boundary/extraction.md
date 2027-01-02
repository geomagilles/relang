# Sharing Lemline infrastructure

## Authorization and provenance

On 2027-01-02, the project owner and Lemline creator explicitly authorized extracting and adapting Lemline infrastructure under MIT for this work.
This supersedes the permission assumption in the [076 assessment](../076-worker-boundary/reuse.md) for that infrastructure.
The plan imports no code and leaves the upstream project and its license unchanged.

Start from [Lemline 5164144](https://github.com/lemline/lemline/tree/5164144630c6494f16c072b6743a430a709db23e).
For each extraction, include a manifest with the source commit and paths, destination, changes,
copyright and MIT notices, test origins and component version. Preserve applicable attribution.
Track third-party code and dependencies separately under their own terms, including SmallRye.
Flag unclear ownership for the affected files before importing them.

## Shared implementation

Build reusable modules with independent tests and no dependency on either workflow engine.
Start in the ReLang build with consumable artifacts and a small independent consumer fixture.
Keep Kotlin and coroutine code where practical and expose Java-callable boundaries.
Lemline adoption and artifact publication are separate work. Verify reuse from the pinned
source and the actual dependency graph. Record any independent replacement with the failed
reuse case, alternatives, tests and maintenance implications before accepting it.

| Boundary | Code to extract or adapt | ReLang responsibility |
| --- | --- | --- |
| Database | DatabaseConfig, DatabaseManager, dialects, bindings, transaction helpers, migration support and generic repositories | Own schema, version refusal, execution identity, revisions and fencing. Borrow one connection for atomic work. |
| Messaging | MessageSubscriber, MessageEmitter, MessageHandler, outbox claim and retry logic, SmallRye connector lifecycle | Own trusted frames, validation, stable keys, acknowledgement policy and admission. |
| SQLite and PGMQ | Lemline SmallRye connectors and their queue clients | Extend transaction participation, root selection and stale settlement checks. |
| Kafka and RabbitMQ | Lemline integration and configuration around the upstream SmallRye connectors | Require fencing, publisher outcome handling, poison isolation and recovery evidence per profile. |
| Effects and coordination | Generic HTTP execution, polling, wait, retry, fork, parent and listener repository operations | Keep language decisions in Core, provider I/O in the runner and committed ownership in the host. |

The reusable database module supplies both queue and coordination code with the same transaction
boundary where supported. Do not mix a reactive pool commit with a JDBC commit and call them atomic.
For independent resources, persist intent and relay evidence together, retry publication with a
stable key and deduplicate on receipt. Never hold a transaction open during an external call.

## Integration and cutover

- Exercise an embedded bootstrap early. Isolate Quarkus startup, injection and shutdown hooks
  in host wiring. Decide the distributed bootstrap from a working connector prototype.
  Keep Core free of framework dependencies and the local installation free of remote clients.
- Preserve the exact frame across SmallRye channels. Lemline's string subscriber and UTF-8 conversions
  need an explicit codec. Account for encoded size limits and invalid input. Use bounded demand,
  keep blocking work off reactive event loops and connect ack and nack to durable settlement.
- Migrate WorkerDatabase to the extracted database module. Move Transport implementations behind
  SmallRye channels during qualification. Remove redundant direct clients, SQL and relay code at
  cutover. Retain the proven path until the replacement passes the same failure cases.
- Run the pinned connector and repository scenarios with adapted fixtures. Prove that both
  SQLite hosts load the same artifacts, including the queue implementation and migrations.
  Record rollbacks, lease races, restart, duplicate suppression, lost acknowledgements and
  shutdown results per profile. Check native discovery and resource inclusion on the local image.

See the [roadmap](../../ROADMAP.md#shared-message-driven-runtime) for sequence and the
[local host plans](../../ROADMAP.md#durable-local-runtime) for foreground ownership and packaging.
