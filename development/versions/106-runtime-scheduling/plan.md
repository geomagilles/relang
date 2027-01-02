# 106 — Park waits and delayed retries in coordination storage

- [ ] Turn the [acceptance case](README.md#acceptance) into a failing test. Compare the linked Lemline implementation with current worker behavior.
- [ ] Apply RFC [035](../../decisions/035-worker-timers.md). Order timer, Tick, cancellation and reply races. Preserve captured clocks, budgets and operation IDs. Exercise missed wakeups, duplicate scans and withdrawal.
- [ ] Transfer ownership atomically from active message to parked record and back. Use an outbox across independent stores. Crash around every enqueue, acknowledgement and cleanup boundary.
- [ ] Compare uninterrupted and fresh-process traces for the same event order. Check recovery, rejection and ownership at each affected handoff.
- [ ] Update affected examples, fixtures, help and Writerside references. Follow the [RFC procedure](../../decisions/README.md#snapshot-and-runtime-compatibility-rfcs) before persistence or compatibility changes.
- [ ] Run focused tests, `verifyFast` and `verifyAll`. Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done), including applicable native checks under the delivery timing rules. Explain exclusions and record [results](verification.md).
