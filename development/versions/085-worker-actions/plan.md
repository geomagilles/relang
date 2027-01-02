# 085 — Connect action runners and recover uncertain requests

- [x] Turn the [acceptance case](README.md#acceptance) into a failing test. Record the baseline and affected consumers.
- [x] Evaluate Lemline CallHttpProcessor, RetryRepository and failure handling. Extract request construction and response handling where possible. Keep ReLang typed outcomes and reconciliation rules authoritative.
- [x] Route committed action commands to relang-runner. Return correlated outcomes to the worker. Preserve attempt identity, policy, cancellation and evidence across retries.
- [x] Test known-unsent withdrawal, stale sender fencing, exhausted retries, HTTP failures and late replies after closure. Keep broker retries separate from provider retries. Document provider idempotency requirements.
- [x] Compare uninterrupted and fresh-process recovery. Update current examples, host documentation and fixtures. Follow the [RFC policy](../../decisions/README.md) before changing persistence or compatibility.
- [x] Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done). Record commands, results, exclusions and backend versions in [verification](verification.md).
- [x] Run `./gradlew :relang-worker:test verifyExecutionGraph`, `verifyFast` and `verifyAll`. Defer combined native checks to 088.
