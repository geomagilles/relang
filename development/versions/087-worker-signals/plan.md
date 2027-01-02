# 087 — Deliver typed signals through a durable inbox

- [ ] Turn the [acceptance case](README.md#acceptance) into a failing test. Record the baseline and affected consumers.
- [ ] Compare Lemline ListenerRepository and listener correlation with ApprovalScenario and SignalBudgetTest. Preserve ReLang admission and FIFO semantics.
- [ ] Route typed signals by execution and signal ID. Preserve accepted order across transport retries. Deliver acceptance and matching as separate Core events.
- [ ] Exercise concurrent receivers, canceled waits, invalid payloads, resource limits and a late signal after closure. Verify broker acknowledgment only after durable handoff or recorded rejection.
- [ ] Compare uninterrupted and fresh-process recovery. Update current examples, host documentation and fixtures. Follow the [RFC policy](../../decisions/README.md) before changing persistence or compatibility.
- [ ] Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done). Record commands, results, exclusions and backend versions in [verification](verification.md).
- [ ] Run `./gradlew :relang-worker:test verifyExecutionGraph`, `verifyFast` and `verifyAll`. Defer combined native checks to 088.
