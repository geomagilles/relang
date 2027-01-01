# 080 — Deliver through PostgreSQL and PGMQ

- [ ] Turn the [acceptance case](README.md#acceptance) into a failing test. Record the baseline and affected consumers.
- [ ] Reuse PgmqClient polling, visibility extension, batch handling and connector tests where compatible. Check whether pooled calls can participate in the caller transaction.
- [ ] Add PGMQ delivery using PostgreSQL persistence. Verify that enqueue joins the state transaction or route through a durable outbox.
- [ ] Test extension availability, transaction boundaries, schema isolation and interrupted batch acknowledgment. Document supported versions and startup diagnostics.
- [ ] Compare uninterrupted and fresh-process recovery. Update current examples, host documentation and fixtures. Follow the [RFC policy](../../decisions/README.md) before changing persistence or compatibility.
- [ ] Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done). Record commands, results, exclusions and backend versions in [verification](verification.md).
- [ ] Run `./gradlew :relang-worker:test verifyExecutionGraph`, `verifyFast` and `verifyAll`. Defer combined native checks to 088.
