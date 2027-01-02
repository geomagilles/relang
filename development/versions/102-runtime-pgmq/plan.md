# 102 — Adapt Lemline’s SmallRye PGMQ connector for atomic handoff

- [ ] Turn the [acceptance case](README.md#acceptance) into a failing test. Record upstream paths, adaptations, notices and test provenance under the [extraction plan](../099-runtime-boundary/extraction.md).
- [ ] Check RFC [031](../../decisions/031-pgmq-delivery.md) against the shared connection and stale claim rules. Exercise queue creation, payload limits, locking, contention and failure to settle.
- [ ] Compare the SQLite trace and SQL categories. For a sequential transition, prohibit a second write to coordination tables merely because PostgreSQL is available.
- [ ] Adapt client tests and prove rollback cannot leak publication through a second pool. Exercise lossless payload encoding, shutdown, lease expiry and nack followed by redelivery through SmallRye.
- [ ] Compare uninterrupted and fresh-process traces for the same event order. Check recovery, rejection and ownership at each affected handoff.
- [ ] Update affected examples, fixtures, help and Writerside references. Follow the [RFC procedure](../../decisions/README.md#snapshot-and-runtime-compatibility-rfcs) before persistence or compatibility changes.
- [ ] Run focused tests, `verifyFast` and `verifyAll`. Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done), including applicable native checks under the delivery timing rules. Explain exclusions and record [results](verification.md).
