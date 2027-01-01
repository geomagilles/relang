# 082 — Verification

## 2027-01-01 UTC — Focused and fast verification

Implementation `9ce481df89dc52b95efae65f35268f3c5b35c447` from `e1182ca7ce68f911f2ccd0af3ba9172c3b1d96ac`.
The [pinned scope](README.md) matches the target specification tree.

The shared transport suite initially failed compilation without the adapter.
Ran against RabbitMQ 4.2.3 with AMQP client 5.25.0 and PostgreSQL 17.
Verified incompatible topology, bounded prefetch, mandatory returns,
process failure after admission and publication, retry delay and a
missing dead-letter route. The single-node test has no replica redundancy.

Independent review reproduced a publisher prefetching its own commands.
Deferred subscription to first poll. A separate consumer now receives
while the publisher remains open. Focused and fast reruns passed.
See [RFC 033](../../decisions/033-rabbit-delivery.md) for Lemline
decisions and the [worker reference](../../../relang-docs/topics/reference-worker.md)
for broker setup. No syntax, guest examples, Core or editor changes.

Ran `./gradlew --no-daemon --continue :relang-worker:test verifyExecutionGraph`
and `./gradlew --no-daemon --continue verifyFast` on macOS arm64 with the Java 21
toolchain, Node 24 and Python 3.13. Aggregate checks used an isolated copy
of indexed inputs excluding unrelated untracked delivery examples.
89 worker tests and 275 JVM conformance cases passed.
All five independent review perspectives cleared. Skill, roadmap,
automation and specification checks passed. Claude review and full
verification pending.

## Native qualification

082 UNVERIFIED through 088. Run verifyNative on the combined reviewed
candidate to compare Core interpreter and compiled step recovery,
the managed runner, shared library and Python hosts. The worker module
targets the JVM.

## 2027-01-01 UTC — PR #129 review

Both regressions failed before the fix. A sink now recovers after
five consecutive failures using real delays. An injected delay records
all twelve waits through confirmed dead lettering (111.75 s total).
Oversized frames fail before publication. Updated timeout, broker size
and replay guidance. Independent rechecks cleared. Reran
:relang-worker:test verifyExecutionGraph and verifyFast successfully
with 91 worker tests and 275 JVM conformance cases.

## 2027-01-01 UTC — Standard verification

Claude cleared `7fb5102ae62d4e0a6193fb24796508dd15a61eac`. Ran
`./gradlew --no-daemon --continue verifyAll` on that revision in the
environment above. All required checks passed including 275 JVM cases,
packaged editors and Writerside. Optional Kotlin configuration and searchable
options tasks skipped. TextMate and native default tests have no sources.
Dedicated tokenization checks passed. Native execution remains deferred
to 088. Only development records changed afterward.

91 worker tests, 43 IntelliJ tests and 181 Writerside pages passed.
