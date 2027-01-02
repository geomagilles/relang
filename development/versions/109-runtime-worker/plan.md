# 109 — Run the distributed CLI on the shared runtime

- [ ] Turn the [acceptance case](README.md#acceptance) into a failing test. Compare the linked Lemline implementation with current worker behavior.
- [ ] Preserve continuous Kafka polling and document supported one-cycle modes. Validate destinations, trust boundaries, module bindings and provider permissions at startup. Do not silently enable external I/O.
- [ ] Define inspection of in-flight message state without consuming it. Distinguish last observed progress from authoritative parked state. Expose rejection, stalls and ownership evidence without logging payloads. Update CLI fixtures and deployment guides.
- [ ] Compare uninterrupted and fresh-process traces for the same event order. Check recovery, rejection and ownership at each affected handoff.
- [ ] Update affected examples, fixtures, help and Writerside references. Follow the [RFC procedure](../../decisions/README.md#snapshot-and-runtime-compatibility-rfcs) before persistence or compatibility changes.
- [ ] Run focused tests, `verifyFast` and `verifyAll`. Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done), including applicable native checks under the delivery timing rules. Explain exclusions and record [results](verification.md).
