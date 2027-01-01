# 078 — Define transport contracts and shared delivery tests

- [ ] Turn the [acceptance case](README.md#acceptance) into a failing test. Record the baseline and affected consumers.
- [ ] Compare Lemline MessageHandler, MessageSubscriber, emitter and namespace APIs. Keep broker metadata separate from Core payloads and operation identity.
- [ ] Define event and command envelopes, delivery identity, durable acceptance, redelivery, publication confirmation and shutdown. Ship a deterministic test transport and reusable adapter suite.
- [ ] Define acknowledgment after durable handoff, bounded consumption, poison message retention and conflicting duplicate handling. Test independent executions and stable per-execution ordering after durable acceptance.
- [ ] Compare uninterrupted and fresh-process recovery. Update current examples, host documentation and fixtures. Follow the [RFC policy](../../decisions/README.md) before changing persistence or compatibility.
- [ ] Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done). Record commands, results, exclusions and backend versions in [verification](verification.md).
- [ ] Run `./gradlew :relang-worker:test verifyExecutionGraph`, `verifyFast` and `verifyAll`. Defer combined native checks to 088.
