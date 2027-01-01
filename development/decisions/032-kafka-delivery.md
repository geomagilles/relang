# RFC 032 — Kafka delivery

Accepted 2027-01-01 for [081](../versions/081-worker-kafka/README.md).
Apply [v0.1 §§9.1–9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries)
and the [snapshot policy](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md).

Precreate a topic per deployment and destination. Use a stable group
per subscription. Send UTF-8 execution keys and opaque RFC 029 values,
with idempotent production and all in-sync replicas acknowledging.
Production durability assumes replicated storage. Use three replicas,
min.insync.replicas=2 and disabled unclean leader election. A lone
in-sync replica could otherwise confirm a command that disappears with
its disk. Keep the intent pending when the required quorum is unavailable.
Allow 65 MiB for requests, topic batches, replication and consumer
fetches to accommodate a 64 MiB frame with its key and metadata.
A lost confirmation can still lead to duplicate publications. Treat a
null value as an empty malformed frame. Use a non-compacted topic with
retention covering outages and retries. Offset reset to earliest is
for new subscriptions. Monitor retention and group expiry separately.

Poll one record at a time. Disable automatic commits. Commit the next
offset after the acknowledged prefix of each partition. Count later
successes against capacity while gaps remain. Retry rewinds the partition
to the failed record and invalidates outstanding attempts at and after
that offset. Discard local attempts on revocation. A rebalance may
revoke all partitions, including ones assigned back. Keep group offsets
outside Core and require durable sink writes before acknowledgment.
No atomic commit across PostgreSQL and Kafka.

Adapt Lemline SmallRye routing and group configuration to the Java
client. Use Handoff quarantine with confirmed retention in place of
NamespaceDeadLetterQueue. Carry over WorkflowConsumerKafkaTest delivery
and producer shutdown cases. Test gaps, lost confirmation, restart,
reassignment and poison values with KafkaTransportTest. Drain or restore
matching topics, groups and state together. RFC 029 handles backward
and forward frame rejection. No new frame or checkpoint version.
