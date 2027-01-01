# RFC 030 — SQLite queue storage

Accepted 2027-01-01 for [079](../versions/079-worker-sqlite/README.md).
Apply [v0.1 §§9.1–9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries)
and the [snapshot policy](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md).

Extend a migrated RFC 028 SQLite file with an independent singleton
worker_queue_schema (version 1) and worker_queue. Each publish creates
a distinct integer primary key, queue name, opaque RFC 029 frame BLOB,
UTC availability in milliseconds and nullable random lease UUID.
Index by queue, availability and row ID. Keep execution and logical
message IDs in the frame. Retain even malformed bytes for handoff.

Take the SQLite writer before checking the schema and selecting a
ready row. Replace the lease and move availability to its expiry.
Delete on acknowledgment or clear the lease and reschedule one millisecond after retry to let ready work proceed.
Require a matching, unexpired lease for either. Shutdown or loss of
the consumer leaves the row recoverable at expiry. Delivery can repeat.
Do not infer execution order or permission to repeat an external effect.

Adapt Lemline's indexed readiness, lease fencing and connector tests.
Use independent Java code and RFC 028 transaction ownership in place
of separate connection and Flyway lifecycles. A caller may enqueue
alongside a successful state change in the same transaction. Keep
quarantine and logical deduplication at the RFC 029 sink.

Create only on first use. Reject earlier and later schema versions,
missing tables and unversioned queues. Drain before removing the
adapter or restore a matching database and binary together. No Core
format changes. Test version rejection, rollback, forced process loss
and stale settlement in SqliteTransportTest.
