# 011 — Verification

## 2026-12-28 — Event transactions

Base `93f2142`. macOS arm64, GraalVM Community 25.6.5.1 and the Gradle wrapper.
The [pinned scope](README.md) applies. Later numeric and absence changes
do not modify §9.1. [RFC 005](../../decisions/005-event-commit.md) is proposed.
No historical build comparisons or release qualification.

- The original host called both handlers when selecting only B. Worker tests
  exposed four revisions for creation and a status read, premature matching,
  stale dispatch and lost surviving work. Reproduced missing terminal evidence,
  combined protobuf events and malformed early replies in StepProgramTest.
- Ran `:relang-core:test` with DurableWorkerTest, BytecodeBackendTest and
  GoldenRecoveryTest in isolation. All 146 then-current tests passed. Later
  worker runs covered deadline expiry before sending and after closure,
  invalidation and sequential receive restarts under both codecs. All 90
  worker tests and 50 StepProgramTest cases passed in focused runs.
- Concurrent Gradle runs collided on class files and the test report. Repeated
  affected tests separately. The focused NativeInterpreterTest and CompiledStepTest
  exercised both orders in fresh processes. All 13 Python adapter tests passed.
- CheckJournal reproduced a released writer lock after a rejected second
  opener, a lost reply on reentrant acknowledgement and an uncorrectable
  rejection. After the fixes, the three process phases recovered A first,
  kept B queued, exposed exactly one C after commit and reached 705.
  Tests distinguish external publication, acknowledgement and local handling.
- Independent reviews checked managed deadlines, suspended and terminal
  operations, the runner journal, launchers, shared traces, diagnostics and
  documentation. No grammar, LSP or syntax highlighting changes are required.
  CheckReference exercises the reference runner and the common fixture.
  The JVM, native interpreter and compiled event adapters compare StepResponse
  messages. Worker fixtures separately use managed requests and both codecs.
- The initial combined runner check rejected the implementation for accepting
  a mistyped early echo. A subsequent same-type mismatch also reproduced.
  The default echo contract now compares the complete successful value.
  External binding owners must validate their outcomes before admission.

Full verification, packaged host checks and native qualification remain pending.

## 2026-12-28 — Review candidate

The step runtime diagnostic regression first reported module.re instead
of custom.re. The corrected JVM and standalone programs report custom.re
at line 2, column 13. The standalone check moved the source before launch.
The executable returned 1 and emitted no response bytes.

Using the SHA-256 procedure in [010](../010-build-identity/verification.md),
the input before and after the run was
`a53a0cf126d14889e6ba0fdb91656991762f85fed66d6ae733a13952a8ca4367`.
`./gradlew --continue verifyFast :relang-compiler:test :relang-native:runnerTest`
passed in 3m45s. All 146 JVM cases, 1,711 core, 18 compiler, 68 documentation
and 46 LSP tests passed without JUnit skips. CheckJournal passed across
processes. Independent rechecks found no outstanding implementation issue.
Full local, native and hosted verification and RFC 005 approval remain open.
