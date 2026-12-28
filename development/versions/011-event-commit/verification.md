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

## 2026-12-28 — Review of 5b0ad8c

Reproduced a noncanonical NaN invalidating its own checkpoint and a 64 KiB
page loop exceeding 16 MiB. Digesting the canonical value and compacting
resolved arguments kept the 256-page regression below 192 KiB. Per-command
metadata still grows. A failed guest continuation now preserves the verified
receipt without speculative work. A completed owner can dispatch a second
request independently of an uncertain first one. Both cases failed first
and passed under JSON and protobuf.

Independent review rechecked all five findings.
`./gradlew --continue :relang-native:runnerTest :relang-core:test --tests '*.StepProgramTest' --tests '*.DurableWorkerTest' --tests '*.GoldenRecoveryTest'`
passed in 2m15s with 188 JUnit tests and no skips. The additional interrupted
send case failed with the original SENT-only acknowledgement loop. Recompiled
runner tests with javac and ran CheckJournal sent and uncertain against the
same native library. Both passed on input
`9a3c099dee818873fb06bd8aa495226d87451ac0acc12c5d1a957146dfd3bb8f`.
Full qualification and RFC approval remain open.

## 2026-12-28 — Review of c9e0d2e

All four invalidation cases first lost the verdict when guest code failed.
Expiry before dispatch and fenced no-effect proof now use the same path
as confirmation. Both codecs retain the reconciled operation and original
frames without speculative commands. Replay raises the guest error again.
Independent review found no remaining issue in these paths.
`./gradlew :relang-core:test --tests '*.DurableWorkerTest'` passed all 96
tests without skips in 6s. Input SHA-256 was
`cc9c01fcac3e16f1da55b20d9ccd80bc0fe4447d1f11219f5a9dbd7a91d24717`.

## 2026-12-28 — Final qualification

The maintainer approved [RFC 005](../../decisions/005-event-commit.md)
subject to passing checks. Tested `423793d` on macOS arm64 with GraalVM
Community 25.6.5.1. The input digest before and after the run was
`cc9c01fcac3e16f1da55b20d9ccd80bc0fe4447d1f11219f5a9dbd7a91d24717`.
`./gradlew --continue verifyAll verifyNative` passed in 12m53s.

- All 1,865 standard JUnit cases passed, including 1,719 core, 18 compiler,
  68 documentation, 46 LSP and 14 IntelliJ tests. Gradle reused the current
  IntelliJ results. Both VS Code host modes, grammar checks, packaging,
  documentation examples and Writerside passed.
- All 49 native JUnit tests passed across compiled programs, interpreter
  and bytecode. JVM and native launchers passed 146 cases each. Fresh-process
  traces, the native runner and interrupted journal phases passed.
- No JUnit skips, failures or errors. IntelliJ's conditional Kotlin
  configuration and searchable options tasks were skipped. Release builds
  and historical migrations are outside this pre-release scope.

The operation table retains bounded evidence per operation and can still
reach the state size limit in long runs. The reference host needs receiver
deduplication and validated custom replies. Canonical contract updates remain
separate. No changes to the specification tree.
