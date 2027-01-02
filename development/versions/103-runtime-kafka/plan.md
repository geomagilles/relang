# 103 — Fence continuation publication and offsets on Kafka

- [ ] Turn the [acceptance case](README.md#acceptance) into a failing test. Compare the linked Lemline implementation with current worker behavior.
- [ ] Review RFC [032](../../decisions/032-kafka-delivery.md). Verify transaction fencing, committed reads and producer identity across hosts. Distinguish broker retries from application duplicates and concurrent external controls.
- [ ] Document retention, compacted metadata and replay limits. Require a fenced coordination record when a broker transaction alone cannot serialize admission. Measure SQL for both paths.
- [ ] Compare uninterrupted and fresh-process traces for the same event order. Check recovery, rejection and ownership at each affected handoff.
- [ ] Update affected examples, fixtures, help and Writerside references. Follow the [RFC procedure](../../decisions/README.md#snapshot-and-runtime-compatibility-rfcs) before persistence or compatibility changes.
- [ ] Run focused tests, `verifyFast` and `verifyAll`. Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done), including applicable native checks under the delivery timing rules. Explain exclusions and record [results](verification.md).
