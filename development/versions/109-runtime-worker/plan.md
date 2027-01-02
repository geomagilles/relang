# 109 — Switch relang-worker to shared database and SmallRye components

- [ ] Turn the [acceptance case](README.md#acceptance) into a failing test. Record upstream paths, adaptations, notices and test provenance under the [extraction plan](../099-runtime-boundary/extraction.md).
- [ ] Preserve continuous Kafka polling and document supported one-cycle modes. Validate destinations, trust boundaries, module bindings and provider permissions at startup. Do not silently enable external I/O.
- [ ] Define inspection of in-flight message state without consuming it. Distinguish last observed progress from authoritative parked state. Expose rejection, stalls and ownership evidence without logging payloads. Update CLI fixtures and deployment guides.
- [ ] Assert actual connector and repository identity for each profile. Test lifecycle, backpressure, configuration errors and shutdown with work in flight. Fail if a retired implementation is selected.
- [ ] Prototype Quarkus startup for the worker and a SQLite-only command using the same lifecycle wiring. Compare with standalone SmallRye startup on identical extracted components. Record the dependencies, shutdown behavior and maintenance trade-offs for 096.
- [ ] Compare uninterrupted and fresh-process traces for the same event order. Check recovery, rejection and ownership at each affected handoff.
- [ ] Update affected examples, fixtures, help and Writerside references. Follow the [RFC procedure](../../decisions/README.md#snapshot-and-runtime-compatibility-rfcs) before persistence or compatibility changes.
- [ ] Run focused tests, `verifyFast` and `verifyAll`. Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done), including applicable native checks under the delivery timing rules. Explain exclusions and record [results](verification.md).
