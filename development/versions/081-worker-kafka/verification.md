# 081 — Verification

## 2027-01-01 UTC — Focused and fast verification

Implementation `542bb0bc0e543bd2ea8a62f800a29d01b8da60da` from `e985eeda9c1640b542f1f01c81478523422fc5db`.
The [pinned scope](README.md) matches the target specification tree.

KafkaTransportTest first failed compilation without the adapter and fixture.
Ran the shared contract with Apache Kafka 4.1.1 and PostgreSQL 17.
Verified broker offsets, live reassignment with an outstanding gap,
restart under the same group, producer death before recording a send,
deduplication, partition isolation, retry, tombstones and thread shutdown.

Independent review reproduced RecordTooLargeException with a 2 MiB event.
Configured producer, consumer and broker limits and reran focused and
fast checks successfully. See [RFC 032](../../decisions/032-kafka-delivery.md)
for Lemline decisions and the [worker reference](../../../relang-docs/topics/reference-worker.md)
for broker limits and trusted network restrictions. No guest syntax,
Core transitions, language examples or editor behavior changed.

Ran `./gradlew --no-daemon --continue :relang-worker:test verifyExecutionGraph`
and `./gradlew --no-daemon --continue verifyFast` on macOS arm64 with the Java 21
toolchain, Node 24 and Python 3.13. Aggregate checks used an isolated copy
of indexed inputs excluding unrelated untracked delivery examples.
77 worker tests and 275 JVM conformance cases passed.
All five independent review perspectives cleared. Skill, roadmap,
automation and specification checks passed. Claude review and full
verification pending.

## Native qualification

081 UNVERIFIED through 088. Run verifyNative on the combined reviewed
candidate to compare Core interpreter and compiled step recovery,
the managed runner, shared library and Python hosts. The worker module
targets the JVM.

## 2027-01-01 UTC — PR #127 review

Updated the reference and RFC to state production replication assumptions,
retention of unconfirmed intents and handling of revoked attempts on
partitions assigned back. The single-node fixture does not test replica
failover. Independent documentation review and :relang-docs:checkExamples
passed. No runtime changes.

## 2027-01-01 UTC — Standard verification

Claude cleared `15d0f025670ee95f61929139a444679a0b897609`. Ran
`./gradlew --no-daemon --continue verifyAll` on that revision in the
environment above. All required checks passed including 275 JVM cases,
packaged editors and Writerside. Optional Kotlin configuration and searchable
options tasks skipped. TextMate and native default tests have no sources.
Dedicated tokenization checks passed. Native execution remains deferred
to 088. Only development records changed afterward.

77 worker tests, 43 IntelliJ tests and 181 Writerside pages passed.
