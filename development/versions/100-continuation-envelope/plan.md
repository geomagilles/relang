# 100 — Extract SmallRye messaging and encode trusted continuations

- [ ] Turn the [acceptance case](README.md#acceptance) into a failing test. Record upstream paths, adaptations, notices and test provenance under the [extraction plan](../099-runtime-boundary/extraction.md).
- [ ] Review an RFC covering [029](../../decisions/029-delivery-envelope.md) and [034](../../decisions/034-worker-transitions.md), deployment trust, source-free module resolution and compatibility refusal. Keep public submissions and replies state-free. Validate origin before trusting a continuation.
- [ ] Test deterministic encoding, size limits including broker overhead and poison handling. Specify safe oversize refusal or durable indirection before acknowledgment. Keep ownership tokens out of Core.
- [ ] Round-trip non-UTF-8 frames byte for byte through a real SmallRye test channel. Define bounded binary or reversible text encoding before connector use. Exercise demand, shutdown, lost publish confirmation and ack/nack callbacks. Reject malformed or oversized input without dispatch.
- [ ] Compare uninterrupted and fresh-process traces for the same event order. Check recovery, rejection and ownership at each affected handoff.
- [ ] Update affected examples, fixtures, help and Writerside references. Follow the [RFC procedure](../../decisions/README.md#snapshot-and-runtime-compatibility-rfcs) before persistence or compatibility changes.
- [ ] Run focused tests, `verifyFast` and `verifyAll`. Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done), including applicable native checks under the delivery timing rules. Explain exclusions and record [results](verification.md).
