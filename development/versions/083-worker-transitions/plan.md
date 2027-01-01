# 083 — Commit one event and its outgoing commands atomically

- [x] Turn the [acceptance case](README.md#acceptance) into a failing test. Record the baseline and affected consumers.
- [x] Adapt Lemline AbstractOutbox, WithOutboxRepository, cleanup and subscriber logic. Replace workflow-specific codecs with the agreed envelopes.
- [x] Connect all four transports to the database worker. Serialize transitions per execution. Persist the consumed event, Core result and ordered intents together. Relay committed intents with stable IDs.
- [x] Move worker coordination behind the 076 adapter. Keep CLI and embedding paths functional. Drive a deterministic echo runner end to end and reject unsupported command families before admission until their handlers are available.
- [x] Test stale publishers, conflicting duplicates, parked events, oversized replies and closed owners. Retain the original event time and queue position. Never call a provider inside the state transaction.
- [x] Compare uninterrupted and fresh-process recovery. Update current examples, host documentation and fixtures. Follow the [RFC policy](../../decisions/README.md) before changing persistence or compatibility.
- [x] Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done). Record commands, results, exclusions and backend versions in [verification](verification.md).
- [x] Recheck RFC 008 and 009 ownership against RFC 028 before moving any coordination from the managed file runner.
- [x] Persist first emission before invoking Core, independently of inbox receipt. Test receipt at 100, emission at 500 and recovery at 700 observing 500.
- [x] Run `./gradlew :relang-worker:test verifyExecutionGraph`, `verifyFast` and `verifyAll`. Defer combined native checks to 088.
