# 087 — Verification

## 2027-01-02 UTC — Focused and fast verification

Implementation `4f744042b35d27abbe251cd8c86cc04dc87c8bc0` from `4152d41fce89618c6d5bb1b34813e42f83d4a1df`.
The [pinned scope](README.md) matches the target specification tree.

WorkerSignalTest covers early approval, process loss, replay, typed refusal,
budget limits, competing matchers, cancellation and closed targets.
The initial focused build lacked internal envelope decoding. After integration
:relang-worker:test --tests '*WorkerSignal*' verifyExecutionGraph passed.
A full worker run exposed non-deterministic field order in a cross-JVM
test fixture. Sorted the fixture fields and repeated the suite. Review
added durable rejection before target creation, admission past parked
inputs and an independent message ID for internal child creation.
Backend fixtures used SQLite JDBC 3.54.1.0, PostgreSQL 17, PGMQ 1.8.1, Kafka 4.1.1 and RabbitMQ 4.2.3.

Compared Lemline ListenerRepository correlation to ApprovalScenario
and SignalBudgetTest. Retained Core selection and admission rules per
RFC 038. See [early approval](../../../relang-docs/topics/reference-worker.md#accepting-an-early-signal)
and [worker guide](../../../relang-worker/README.md). Host-only change.
No new guest syntax, diagnostic surface in editors, lowering, Core
snapshot changes or action provider execution.

Ran `./gradlew --no-daemon --continue :relang-worker:test verifyExecutionGraph`
and `./gradlew --no-daemon --continue verifyFast` on macOS arm64 with the Java 21
toolchain, Node 24 and Python 3.13. Aggregate checks used an isolated copy
of indexed inputs excluding unrelated untracked delivery examples.
175 worker tests and 282 JVM conformance cases passed.
All five independent review perspectives cleared. Skill, roadmap,
automation and specification checks passed. Claude review and full
verification pending.

## Native qualification

087 UNVERIFIED through 088. Run verifyNative on the combined reviewed
candidate to compare Core interpreter and compiled step recovery,
the managed runner, shared library and Python hosts. The worker module
targets the JVM.

## 2027-01-02 UTC — PR #136 review

Recorded stalled ordinary transitions in worker_stalled. Reproduced unsupported and failing matches and oversized continuation after a reply. Verified later acceptance, replay and cancellation. Focused WorkerSignalTest, independent recheck and verifyFast passed with 178 worker tests.

## 2027-01-02 UTC — Integrated target

WorkerActionTest.stalledReplyRefusesControlAndPreventsNewSends failed before the fix. At 9f06a4ea all 14 focused signal and stalled-payment cases and verifyFast passed. The previous 178-test run used the implementation at 8f73ce50. Integrated 047 (3d063a94) at e5065e96. Repeated verifyFast with 179 worker tests and 286 JVM conformance cases.

## 2027-01-02 UTC — Standard verification

Claude cleared `b0d9020044d22c07f38ac33acf809c7d5f524638`. Ran
`./gradlew --no-daemon --continue verifyAll` on that revision in the
environment above. All required checks passed including 286 JVM cases,
packaged editors and Writerside. Optional Kotlin configuration and searchable
options tasks skipped. TextMate and native default tests have no sources.
Dedicated tokenization checks passed. Native execution remains deferred
to 088. Only development records changed afterward.

179 worker tests, 46 IntelliJ tests and 181 Writerside pages passed.
