# 083 — Verification

## 2027-01-01 UTC — Focused and fast verification

Implementation `5b5e9defb4522f7b5d6c498f0af20be07b340a3b` from `c513b07ff0531e3be809bd8de1c91db3c0538c04`.
The [pinned scope](README.md) matches the target specification tree.

WorkerLoopTest first failed compilation without the loop. Both orders
of [queued](../../../conformance/events/queued/scenario.json) returned
705 across SQLite JDBC 3.54.1.0, PostgreSQL 17 with PGMQ 1.8.1, Kafka
4.1.1 and RabbitMQ 4.2.3. Tested fresh JVM exit after preparation and
publication, forced intent rollback, receipt at 100, emission at 500,
recovery at 700, duplicate admission, stale publishers, closed owners,
oversized replies, controls and adjacent journal version refusal.

Independent reviews prompted a failing cancellation regression, fencing
under the owner lock, blocker recheck and restart discovery. A rerun
failed on PostgreSQL startup with Docker disk full. Cleaned up tracked
fixture volumes and changed teardown to remove anonymous volumes.
Focused and fast reruns passed. See [RFC 034](../../decisions/034-worker-transitions.md)
for Lemline decisions and RFC 008/009 ownership, and the
[worker reference](../../../relang-docs/topics/reference-worker.md)
for the current echo scope. No syntax, guest or editor changes.

Ran `./gradlew --no-daemon --continue :relang-worker:test verifyExecutionGraph`
and `./gradlew --no-daemon --continue verifyFast` on macOS arm64 with the Java 21
toolchain, Node 24 and Python 3.13. Aggregate checks used an isolated copy
of indexed inputs excluding unrelated untracked delivery examples.
107 worker tests and 275 JVM conformance cases passed.
All five independent review perspectives cleared. Skill, roadmap,
automation and specification checks passed. Claude review and full
verification pending.

## Native qualification

083 UNVERIFIED through 088. Run verifyNative on the combined reviewed
candidate to compare Core interpreter and compiled step recovery,
the managed runner, shared library and Python hosts. The worker module
targets the JVM.

## 2027-01-01 UTC — PR #130 review

Reproduced three failures covering unsent cancellation, a claimed echo
with lost confirmation, and deferred unsupported work. Added locked
withdrawal proof, queued reply validation, recovery of claimed echo
delivery and control quarantine. An independent recheck reproduced
a blocked cancel after oversized resume. Quarantine oversized controls
and retain oversized replies. Updated troubleshooting instructions.

An initial run encountered Kafka and PGMQ startup failures with Docker
storage exhausted. Added explicit PostgreSQL volume teardown and
verified no volume growth. Reran :relang-worker:test verifyExecutionGraph,
focused WorkerTransitionTest after the last fix, and verifyFast.
112 worker tests and 275 JVM conformance cases passed. Independent
rechecks cleared.

## 2027-01-01 UTC — PR #130 review

Reproduced immediate start suspension without a recoverable position.
Commit the blocked admission record, diagnostic and input atomically.
Reject starts too large for the blocked record. The one-byte test failed
before that check and now accepts a corrected start under a new ID.
Focused WorkerTransitionTest and graph checks passed. Docker storage
pressure interrupted Kafka testing. After cleaning unused test volumes,
verifyFast passed with 114 worker tests and 275 JVM conformance cases.
Independent rechecks cleared.

## 2027-01-01 UTC — Standard verification

Claude cleared `234820280e76bc2d243f85071ddbf4eb4d88dd64`. Ran
`./gradlew --no-daemon --continue verifyAll` on that revision in the
environment above. All required checks passed including 275 JVM cases,
packaged editors and Writerside. Optional Kotlin configuration and searchable
options tasks skipped. TextMate and native default tests have no sources.
Dedicated tokenization checks passed. Native execution remains deferred
to 088. Only development records changed afterward.

114 worker tests, 43 IntelliJ tests and 181 Writerside pages passed. The first review fix was b715015c, the second is the full revision above.
