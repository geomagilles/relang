# 084 — Schedule durable timers and deadlines

- [ ] Turn the [acceptance case](README.md#acceptance) into a failing test. Record the baseline and affected consumers.
- [ ] Adapt WaitRepository and AbstractScheduledTask from Lemline. Compare clock precision, claim expiry and restart behavior with TimerScenario.
- [ ] Persist due times and emit explicit timer events. Keep scheduling outside Core and use its existing resolution rules.
- [ ] Test equal deadlines, early delivery, clock boundaries and a poller crash after enqueue. Preserve Core ordering and distinguish a timer firing from a deadline tick.
- [ ] Compare uninterrupted and fresh-process recovery. Update current examples, host documentation and fixtures. Follow the [RFC policy](../../decisions/README.md) before changing persistence or compatibility.
- [ ] Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done). Record commands, results, exclusions and backend versions in [verification](verification.md).
- [ ] Run `./gradlew :relang-worker:test verifyExecutionGraph`, `verifyFast` and `verifyAll`. Defer combined native checks to 088.
