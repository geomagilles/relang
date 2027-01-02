# 110 — Qualify crash recovery and coordination costs on four transports

- [ ] Turn the [acceptance case](README.md#acceptance) into a failing test. Compare the linked Lemline implementation with current worker behavior.
- [ ] Check producer loss, broker restart, stale ownership, SQL outage and transition between local work and synchronization. Assert no missing intent, double admission, lost terminal result or repeated confirmed effect.
- [ ] For a sequential echo chain with a cached module and no external controls, assert zero coordination reads and writes wherever the queue supplies durable ownership and deduplication. Report per-profile queue traffic, queue SQL, coordination reads and writes, provider evidence and optional telemetry separately. Fail unexpected per-step checkpoint writes on eligible paths. Document every required fallback and measured cost.
- [ ] Compare uninterrupted and fresh-process traces for the same event order. Check recovery, rejection and ownership at each affected handoff.
- [ ] Update affected examples, fixtures, help and Writerside references. Follow the [RFC procedure](../../decisions/README.md#snapshot-and-runtime-compatibility-rfcs) before persistence or compatibility changes.
- [ ] Run focused tests, `verifyFast` and `verifyAll`. Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done), including applicable native checks under the delivery timing rules. Explain exclusions and record [results](verification.md).
