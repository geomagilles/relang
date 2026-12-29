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
  code sees emission time. The initial candidate incorrectly canceled
  losing timers. The review below supersedes that result. An unsent request with cancellation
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

## 2026-12-29 — Review after 5c4c169

`./gradlew --continue verifyNative` passed on 5c4c169 with GraalVM Community
25.6.5.1, including 150 native cases, 13 compiled program tests, 15 bytecode
tests, 21 interpreter tests, native compiler launches and byte-identical
runner transitions. New core inputs require a new qualification.

Nine failing cases in ManagedProtocolTest and EngineReplayTest reproduced
the review findings. The [timer rule](../../../specs/v0.1/relang-timers-proposal.md)
keeps the losing timer live after an `or` race. Its alias receives the real
timestamp. Closing the owner still releases pending timers. The worker now
resumes an earlier composite settled through withdrawn receives. It can
accept signals while a ready wait is blocked on an unknown delivery but
cannot match them before that continuation runs. Both codecs passed.
The focused `:relang-core:test` run with StepProtocolTest, StepProgramTest,
ManagedProtocolTest, EngineReplayTest, ManagedTransitionTest, DurableWorkerTest,
WorkerLifecycleTest, DeterministicTableTest and TransitionEngineTest passed
239 tests with no skips.

Two more counterexamples extended coverage to a timer inside a losing
join and matching after policy revalidation but before Resume. Both
failed on the intermediate build. With the guards in place the same
focused suites passed 240 cases using isolated core outputs. A clean
invocation of `./gradlew --continue verifyFast` passed with 1,853 core
tests and 150 JVM cases. No failures or skips. Digest of the 737 inputs
`3e0b753710520ab55be1d68bcd1dcec09932ae440b003e8cd3e396c7e3aa1201`.

### Join regression

Extended the earlier composite test so the withdrawn receives settle an
OR and then an AND without cancellation flags on either composite. Both
codecs assert OrFailed and AndFailed and resume to 42. The isolated
`./gradlew --continue :relang-core:test --tests '*.ManagedProtocolTest'`
run passed 30 tests. Only this test and the record changed after 40fddc8.

## 2026-12-29 — Final checks

On macOS arm64 with JDK 21, `./gradlew --continue verifyFast` passed again
and `./gradlew --continue verifyAll` passed on `25fc32ebc6d1b710ad4bcd728e7698c5faf2f61d`
in 2m 47s. The 737-file input digest remained
`ec9c319ad4c4c2c68fc5d7b8a76e01abf83cd8597fb95558a726e98e0a1fce93`.
Concurrent roadmap edits outside the PR affected development records only.
Gradle executed 21 tasks and reused 57. Checked the XML reports under each
module's `build/test-results`. All 1,853 core, 18 compiler, 71 documentation,
15 IntelliJ and 48 LSP tests passed. No JUnit skips. All 150 JVM cases,
installed and unpacked VS Code, IntelliJ packaging and Writerside passed.
The conditional Kotlin configuration check and three optional searchable
options tasks were skipped. No changes to parser, type checker, diagnostics
or editor features were required.

`./gradlew --continue verifyNative` passed again on the corrected core
`40fddc8` with GraalVM Community 25.6.5.1 in 10m 33s. The only later
non-record change was the ManagedProtocolTest join assertion. No native
source, test input, fixture, artifact, build or toolchain change. All
150 native cases, 13 compiled programs, 15 native bytecode tests and
21 interpreter tests passed. No skips. Both compiler launches, standalone
programs, shared library, byte-for-byte transition comparison and external
runner restart checks passed. No release requested.

The shared engine remains limited to the supported events of each host.
Reference and managed journal formats are unchanged. Persisting the managed
event and its first emission time before evaluation remains in 063.
