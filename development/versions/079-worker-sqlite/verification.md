# 079 — Verification

## 2027-01-01 UTC — Focused and fast verification

Implementation `42e54add4193727a8811c95ac896e1cd3d93696b` from `e56343a730a7f922c50d5d8cb3aceaa934ad62cf`.
The [pinned scope](README.md) matches the target specification tree.

The forced consumer halt test initially failed to compile because
SqliteTransport was absent. The shared suite and file-backed tests now
cover stale leases, busy recovery, delayed frames, competing pollers,
shutdown, atomic checkpoint rollback, versions 0 and 2, and recovery
after process death using SQLite JDBC 3.54.1.0.

Independent review reproduced starvation with two executions due at the
same time. A first edit omitted SQL bindings and failed settlement tests.
Restoring the bindings and delaying retry by one millisecond passed the
focused and fast suites again. See [RFC 030](../../decisions/030-sqlite-queue.md)
for Lemline adaptations and the [worker reference](../../../relang-docs/topics/reference-worker.md)
for deployment. Host storage only. No syntax, guest examples, Core
transitions or language tooling changed.

Ran `./gradlew --no-daemon --continue :relang-worker:test verifyExecutionGraph`
and `./gradlew --no-daemon --continue verifyFast` on macOS arm64 with the Java 21
toolchain, Node 24 and Python 3.13. Aggregate checks used an isolated copy
of indexed inputs excluding unrelated untracked delivery examples.
48 worker tests and 275 JVM conformance cases passed.
All five independent review perspectives cleared. Skill, roadmap,
automation and specification checks passed. Claude review and full
verification pending.

## Native qualification

079 UNVERIFIED through 088. Run verifyNative on the combined reviewed
candidate to compare Core interpreter and compiled step recovery,
the managed runner, shared library and Python hosts. The worker module
targets the JVM.

## 2027-01-01 UTC — PR #125 review

After correcting the test callback's checked exception handling, the
driver's pooled connection reproduced "cannot rollback - no transaction
is active". Reset the driver flag on failed BEGIN. Repeated contention,
claim and acknowledgment on one physical connection now pass. Reran
:relang-worker:test verifyExecutionGraph and verifyFast successfully
with 49 worker tests and 275 JVM cases. Independent rechecks cleared.

## 2027-01-01 UTC — Standard verification

Claude cleared `b4bb7cffeafae11b3e4f09fd342bdb5940b4283a`. Ran
`./gradlew --no-daemon --continue verifyAll` on that revision in the
environment above. All required checks passed including 275 JVM cases,
packaged editors and Writerside. Optional Kotlin configuration and searchable
options tasks skipped. TextMate and native default tests have no sources.
Dedicated tokenization checks passed. Native execution remains deferred
to 088. Only development records changed afterward.

49 worker tests, 43 IntelliJ tests and 181 Writerside pages passed. The pooled test exercises Xerial's own handles.
