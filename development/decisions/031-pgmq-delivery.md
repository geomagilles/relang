# RFC 031 — PGMQ delivery

Accepted 2027-01-01 for [080](../versions/080-worker-pgmq/README.md).
Apply [v0.1 §§9.1–9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries)
and the [snapshot policy](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md).

Qualify PostgreSQL 17. Require PGMQ 1.8.1. Use dedicated durable
nonpartitioned queues in the extension's pgmq schema, with distinct
names per deployment and destination. Provision via pgmq.create.
Never truncate, replace or reset sequences while clients are alive.
Keep RFC 028 state tables in the selected worker schema.

Store one RFC 029 frame per message as a JSON string containing
canonical padded standard Base64. Return unexpected wrappers as
PostgreSQL JSON text encoded in UTF-8 for durable quarantine.
Send with pgmq.send on the caller's transaction for atomic enqueue.

Adapt Lemline PgmqClient polling and visibility management in JDBC.
Borrow the worker connection instead of opening a second transaction.
Read one item with pgmq.read and skip locked rows. Build batches by
polling up to the in-flight limit. Settle each member independently.
Lock the row and verify msg_id, read_ct and live vt against server time
before pgmq.delete or pgmq.set_vt. Delay retries one second to allow
other ready work to progress. Bound the acceptance window by visibility.
Expired work may repeat. Never extend a stale attempt.

Test adjacent extension rejection, invalid frames, competing readers,
rollback, partial acknowledgment, restart and stale settlement in
PgmqTransportTest. Drain before changing the wrapper or extension,
or restore matching database and host together. No Core format changes.
