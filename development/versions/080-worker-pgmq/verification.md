# 080 — Verification

## 2027-01-01 UTC — Focused and fast verification

Implementation `36737bdde4da76d80d957bea117a0b6982bad431` from `7d333274648dfa8f3c44bf84fb611be9ec9364be`.
The [pinned scope](README.md) matches the target specification tree.

The expiry test first failed to compile because PgmqTransport was absent.
Ran the shared contract against ghcr.io/pgmq/pg17-pgmq:v1.8.1. Verified
rollback, concurrent claims, recovery after partial acknowledgment and
child process death, shadow tables, invalid wrappers, missing extension,
unlogged queue refusal and version checks for 1.8.0 and 1.8.2.

Independent review led to a failing ACCESS EXCLUSIVE lock test.
Limited PostgreSQL poll lock waits and moved I/O outside the monitor.
Clarified privileges and version requirements. Reran focused and fast
checks successfully. See [RFC 031](../../decisions/031-pgmq-delivery.md)
for Lemline decisions and the [worker reference](../../../relang-docs/topics/reference-worker.md)
for setup. No syntax, guest examples, Core transitions or editor changes.

Ran `./gradlew --no-daemon --continue :relang-worker:test verifyExecutionGraph`
and `./gradlew --no-daemon --continue verifyFast` on macOS arm64 with the Java 21
toolchain, Node 24 and Python 3.13. Aggregate checks used an isolated copy
of indexed inputs excluding unrelated untracked delivery examples.
63 worker tests and 275 JVM conformance cases passed.
All five independent review perspectives cleared. Skill, roadmap,
automation and specification checks passed. Claude review and full
verification pending.

## Native qualification

080 UNVERIFIED through 088. Run verifyNative on the combined reviewed
candidate to compare Core interpreter and compiled step recovery,
the managed runner, shared library and Python hosts. The worker module
targets the JVM.

## 2027-01-01 UTC — PR #126 review

Reproduced a schema permission failure on opening an existing queue
as a non-owner during another writer's uncommitted send. Check existence
before creation and keep durability validation on both paths. Documented
role grants. The non-owner can now publish, poll and acknowledge without
waiting for that send. Reran :relang-worker:test verifyExecutionGraph
and verifyFast with 64 worker tests and 275 JVM cases passing.
Independent rechecks cleared.

## 2027-01-01 UTC — Standard verification

Claude cleared `71e6e397dae42960da5d8c610150349969b66c7e`. Ran
`./gradlew --no-daemon --continue verifyAll` on that revision in the
environment above. All required checks passed including 275 JVM cases,
packaged editors and Writerside. Optional Kotlin configuration and searchable
options tasks skipped. TextMate and native default tests have no sources.
Dedicated tokenization checks passed. Native execution remains deferred
to 088. Only development records changed afterward.

64 worker tests, 43 IntelliJ tests and 181 Writerside pages passed.
