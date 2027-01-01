# 085 — Connect action runners and recover uncertain requests

- [ ] Turn the [acceptance case](README.md#acceptance) into a failing test. Record the baseline and affected consumers.
- [ ] Evaluate Lemline CallHttpProcessor, RetryRepository and failure handling. Extract request construction and response handling where possible. Keep ReLang typed outcomes and reconciliation rules authoritative.
- [ ] Route committed action commands to relang-runner. Return correlated outcomes to the worker. Preserve attempt identity, policy, cancellation and evidence across retries.
- [ ] Test known-unsent withdrawal, stale sender fencing, exhausted retries, HTTP failures and late replies after closure. Keep broker retries separate from provider retries. Document provider idempotency requirements.
- [ ] Compare uninterrupted and fresh-process recovery. Update current examples, host documentation and fixtures. Follow the [RFC policy](../../decisions/README.md) before changing persistence or compatibility.
- [ ] Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done). Record commands, results, exclusions and backend versions in [verification](verification.md).
- [ ] Run `./gradlew :relang-worker:test verifyExecutionGraph`, `verifyFast` and `verifyAll`. Defer combined native checks to 088.
