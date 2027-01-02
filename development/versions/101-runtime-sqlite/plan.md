# 101 — Adapt Lemline’s SmallRye SQLite connector for atomic handoff

- [ ] Turn the [acceptance case](README.md#acceptance) into a failing test. Record upstream paths, adaptations, notices and test provenance under the [extraction plan](../099-runtime-boundary/extraction.md).
- [ ] Define the ownership and deduplication contract for all adapters before enabling this path. Fence duplicate starts, competing consumers and stale predecessors. Retain tombstones for the supported replay window.
- [ ] Adapt RFC [030](../../decisions/030-sqlite-queue.md). Expose counters distinguishing queue SQL from coordination and catalog SQL. Demonstrate a sequential echo chain without a second workflow checkpoint write per step.
- [ ] Adapt connector and process tests. Trace connection identity across the transaction. Test stale leases, invalid UTF-8 bytes through the agreed codec and shutdown with unacknowledged deliveries.
- [ ] Compare uninterrupted and fresh-process traces for the same event order. Check recovery, rejection and ownership at each affected handoff.
- [ ] Update affected examples, fixtures, help and Writerside references. Follow the [RFC procedure](../../decisions/README.md#snapshot-and-runtime-compatibility-rfcs) before persistence or compatibility changes.
- [ ] Run focused tests, `verifyFast` and `verifyAll`. Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done), including applicable native checks under the delivery timing rules. Explain exclusions and record [results](verification.md).
