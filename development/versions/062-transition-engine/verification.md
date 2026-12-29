# 062 — Verification

## 2026-12-29 — Baseline

macOS arm64, JDK 21. Started from `6a2ea00` after 061 merged. The
specification tree matches `3195b86`. Before implementation ran
`./gradlew --continue :relang-core:test` with class filters for
ExecutionProtocolTest, StepProtocolTest, ManagedProtocolTest, StepProgramTest,
WorkerLifecycleTest, CommandIdentityTest, EventTimeTest, ProtocolBlockerTest,
RunnerIdentityTest and GoldenRecoveryTest. All passed, including both reply
orders and the JSON and protobuf crash matrix. The old worker rejected a
second copy of a committed receipt. The revised test requires the reopened
worker to return unchanged state and leave the checkpoint bytes intact.

## 2026-12-29 — Integrated engine

Ran the same command with the baseline filters plus DeterministicTableTest,
TransitionEngineTest, EngineReplayTest, ManagedTransitionTest and DurableWorkerTest.
305 passed without skips. The first integration needed coordinated attempt ID
arguments and Java 21 switch syntax. The duplicate confirmation test failed in
both codecs before the worker used the new engine. The FIFO test needed to
handle a fallible receive. Additional review reproduced a source mismatch
escaping the typed API and a released timer firing while its owner was live.
A blanket cancellation guard then stranded a request alias. The corrected
tests check all of the following.

- EngineReplayTest compares the two backends across a manual checkpoint
  and checks that every clock read uses the event timestamp. It rejects
  malformed replies, a changed source, a non-head match and early firing.
- Replaying a delayed timer reports the observed firing time while awakened
  code sees emission time. A losing timer resolves as ActionCanceled,
  including through an alias. The equal-deadline restart test now checks
  this effective cancellation under §6.7. An unsent request with cancellation
  requested cannot dispatch but can time out while the owner is live.
- ManagedProtocolTest checks byte-preserving confirmation redelivery in
  both orders of the queued scenario. Only 7 issues 700 and both yield 705.
  ManagedTransitionTest preserves evidence after errors. GoldenRecoveryTest
  exercises process termination around commit and publication.
- StepProtocolTest compares immutable inputs, commands and state after
  reloading the compiled program. A blocked raw reply stays queued under
  the existing step contract. DeterministicTableTest compares JSON and
  protobuf identities after restart.

A combined run with test filters correctly failed the verifyFast report
check because LocatedDiagnosticTest was excluded. The separate unfiltered
`./gradlew --continue verifyFast` passed, including 1,848 core tests and
150 JVM conformance cases. No JUnit skips. Inputs outside development
records and specifications (737 files) had digest
`0e1bcef98ba4fb92058b36201e7017afd25891e11853942aeb94f66d17144fef`.

Full local verification, native qualification and hosted review remain
pending. No new syntax, typing, lowering, persisted fields, tags or ABI.
Current-build checkpoints only. Durable envelopes and publication keys
belong to 063. The §8.1 clock discrepancy in RFC 008 still needs separate
specification review.
