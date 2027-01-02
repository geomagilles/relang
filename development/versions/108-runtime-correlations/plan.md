# 108 — Reuse parent and listener repositories for child and signal coordination

- [ ] Turn the [acceptance case](README.md#acceptance) into a failing test. Record upstream paths, adaptations, notices and test provenance under the [extraction plan](../099-runtime-boundary/extraction.md).
- [ ] Reuse RFC [037](../../decisions/037-worker-children.md) and [038](../../decisions/038-worker-signals.md). Test deferred child creation, signal acceptance before matching, late replies, child deadlines and committed surviving effects. A control must fence conflicting dispatch before it can win.
- [ ] Specify transitions into and out of shared coordination, including cancellation arriving before a lookup finds a parked row. Preserve terminal evidence and refuse stale messages after cleanup.
- [ ] Adapt parent and listener tests. Crash after matching and before reporting. Redeliver through the connector and verify one accepted signal and one child outcome.
- [ ] Compare uninterrupted and fresh-process traces for the same event order. Check recovery, rejection and ownership at each affected handoff.
- [ ] Update affected examples, fixtures, help and Writerside references. Follow the [RFC procedure](../../decisions/README.md#snapshot-and-runtime-compatibility-rfcs) before persistence or compatibility changes.
- [ ] Run focused tests, `verifyFast` and `verifyAll`. Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done), including applicable native checks under the delivery timing rules. Explain exclusions and record [results](verification.md).
