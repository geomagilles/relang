# 077 — Persist worker transactions in SQLite and PostgreSQL

- [ ] Turn the [acceptance case](README.md#acceptance) into a failing test. Record the baseline and affected consumers.
- [ ] Evaluate DatabaseConfig, MigrationManager, column bindings and repository operations in lemline-runner-common. Separate reusable SQL from InstanceMessage fields.
- [ ] Persist execution identity, pinned code, checkpoint, revision, inbox, operation evidence and outgoing intents in both databases. Provide transactional access for worker clients.
- [ ] Review schema and retention under the RFC policy. Test duplicate IDs with different payloads, stale claims, rollback, migration locks and isolation across executions on both engines.
- [ ] Compare uninterrupted and fresh-process recovery. Update current examples, host documentation and fixtures. Follow the [RFC policy](../../decisions/README.md) before changing persistence or compatibility.
- [ ] Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done). Record commands, results, exclusions and backend versions in [verification](verification.md).
- [ ] Run `./gradlew :relang-worker:test verifyExecutionGraph`, `verifyFast` and `verifyAll`. Defer combined native checks to 088.
- [ ] Confirm additive JVM storage ownership under [RFC 028](../../decisions/028-worker-storage.md) against RFC 008 and 009.
