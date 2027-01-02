# 088 — Qualify worker recovery across all four transports

- [x] Turn the [acceptance case](README.md#acceptance) into a failing test. Record the baseline and affected consumers.
- [x] Reuse Lemline integration fixtures, broker startup tests and shutdown scenarios. Publish one backend matrix with exact versions and reproducible commands.
- [x] Ship a repeatable deployment and recovery suite for the four supported database and messaging pairs. Compare against direct JVM transitions using identical committed event order.
- [x] Run competing processes on distributed profiles and reopen SQLite independently. Inject duplicate deliveries, stale claims, delayed replies and outages. Show progress after recovery, bounded backlog and no lost committed work. Record every profile separately.
- [x] Run the [045 sequential map](../045-immediate-map/README.md) crash case on SQLite, PGMQ, Kafka and RabbitMQ. Redeliver the fourth item’s reply after restart. On each transport check that the first three results survive, the fourth appears once and the shared total is updated exactly once for that item.
- [x] Compare uninterrupted and fresh-process recovery. Update current examples, host documentation and fixtures. Follow the [RFC policy](../../decisions/README.md) before changing persistence or compatibility.
- [x] Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done). Record commands, results, exclusions and backend versions in [verification](verification.md).
- [x] Run `./gradlew :relang-worker:test verifyExecutionGraph`, `verifyFast` and `verifyAll`. Defer combined native checks to 088.
