# 079 — Run embedded queues on SQLite

- [x] Turn the [acceptance case](README.md#acceptance) into a failing test. Record the baseline and affected consumers.
- [x] Start from Lemline SqliteQueue, SqliteDatabase, migration resources and connector settlement tests. Check transaction ownership before sharing a connection.
- [x] Provide local durable delivery without a broker. Use the same SQLite transaction for state and queue writes when sharing a database.
- [x] Test rollback of enqueue with a checkpoint, competing pollers, busy database recovery, delayed delivery and bounded shutdown. Document the embedded deployment.
- [x] Compare uninterrupted and fresh-process recovery. Update current examples, host documentation and fixtures. Follow the [RFC policy](../../decisions/README.md) before changing persistence or compatibility.
- [x] Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done). Record commands, results, exclusions and backend versions in [verification](verification.md).
- [x] Run `./gradlew :relang-worker:test verifyExecutionGraph`, `verifyFast` and `verifyAll`. Defer combined native checks to 088.
