# 088 — Verification

## 2027-01-02 UTC — Focused and fast verification

Implementation `a5b554314ff3ffda4166b26f588bb332940c3a19` from `b6844eb58f0f03da48acc1247f5d57b6651e3238`.
The [pinned scope](README.md) matches the target specification tree.

Before 088 the per-feature tests did not combine child creation, signal
acceptance, provider reconciliation and late replies or replay the fourth
map reply through each queue. The first run failed to parse the test
conditional. The next rejected an unqualified signal in the linked module.
Corrected the fixture to compare with false and use http.Approval.
No production changes were required.

WorkerRecoveryTest compares each stored response, checkpoint and
command with a direct JVM step. Independent review added losses after
a claim and a reservation, a fenced first attempt, a confirmed replacement
and SQL checks for both receipts. WorkerCompetitionTest exercises stale
claims across JVMs. WorkerMapRecoveryTest halts the process after the
fourth admission before acknowledgment and verifies the saved prefix,
four resolutions and total 20 on redelivery. The 12 cases passed with
no skips. See [restart guidance](../../../relang-docs/topics/reference-worker.md#restarting-after-interruption).
Applied [Lemline fixture patterns](../076-worker-boundary/reuse.md) to
the existing ReLang deployment fixtures without importing licensed code.
No new guest syntax, diagnostics, lowering, Language Guide behavior,
editor features, persisted formats or compatibility changes.

## Recovery matrix

Ran `./gradlew :relang-worker:test --tests '*WorkerRecoveryTest' --tests '*WorkerCompetitionTest' --tests '*WorkerMapRecoveryTest' verifyExecutionGraph`.
The [fixture matrix](../../../relang-worker/README.md#reproducing-worker-recovery)
lists the image tags and JDBC, Kafka and AMQP client versions.
Image identities from `docker image inspect` on this host follow.

| Queue and database | Parent and receipts | Publisher competition | Fourth map reply | Image SHA-256 |
| --- | --- | --- | --- | --- |
| SQLite JDBC 3.54.1.0 | Pass | Pass | Pass | Local file |
| PGMQ 1.8.1 on PostgreSQL 17.7 | Pass | Pass | Pass | `f38e323c4817b5aa4116eb74b102279211cd344d81335d5fdfe3d4f0c8034a99` |
| Kafka 4.1.1 with PostgreSQL 17.10 | Pass | Pass | Pass | `0bc1bb2478f45b6cea78864df86acdc11e8df2c5172477819a4d12942cbe5d40` |
| RabbitMQ 4.2.3 with PostgreSQL 17.10 | Pass | Pass | Pass | `e831b3cdc1e6a3abd86bb67a75a54b319f5a2fc4dc3adf68e73417bbd266ef8b` |

Both external brokers used PostgreSQL image
`2203e6282d9e7de7c24d7da234e2a744fb325df366a3fd8ed940e8abbee39527`.
Single-node tests use deterministic clocks, a provider fixture and injected
publication errors. Cluster failover, retention beyond an outage and live
HTTP services are outside these results.

## Standard checks before publication


Ran `./gradlew --no-daemon --continue :relang-worker:test verifyExecutionGraph`
and `./gradlew --no-daemon --continue verifyFast` on macOS arm64 with the Java 21
toolchain, Node 24 and Python 3.13. Aggregate checks used an isolated copy
of indexed inputs excluding unrelated untracked delivery examples.
191 worker tests and 286 JVM conformance cases passed.
All five independent review perspectives cleared. Skill, roadmap,
automation and specification checks passed. Claude review and full
verification pending.

## Native qualification

088 UNVERIFIED through 088. Run verifyNative on the combined reviewed
candidate to compare Core interpreter and compiled step recovery,
the managed runner, shared library and Python hosts. The worker module
targets the JVM.

## 2027-01-02 UTC — Integrated target

Claude cleared 890c9f67. Its verifyAll passed including all 181 Writerside
pages. The final-stage verifyNative run on that candidate passed the
275 eligible interpreter cases, compiled programs, library, managed and
external runners and 143 Python tests. The isolated test selection excluded
045–047 pending 049. During that run, 048 merged on main. These results
apply only to the earlier candidate.

Integrated 12bc8bfe at 1cdb0383. Kept both worker README sections and
both dashboard records. The specification pin still matches. All five
review perspectives cleared again. Repeated :relang-worker:test
verifyExecutionGraph and verifyFast using the commands above. Passed
193 worker tests, including all 12 matrix cases, 289 JVM conformance
cases, 2590 core, 948 runner, 19 compiler, 387 docs and 63 LSP tests.
Repeat full and eligible native verification after review. Keep the
separate 045–048 native deferral through 049.
