# 064 — Verification

## 2026-12-29 · Integrated implementation

Base `33d6401`, macOS arm64, JDK 21, GraalVM Community 25.6.5.1+2.1, system C11 compiler.
The [approved RFC 009](../../decisions/009-native-runner.md) changes the library dependency
and adds a managed ABI alongside step ABI 1. No stored allocation or language change.

- `./gradlew --continue verifyFast :relang-native:runnerTest` passed in 5m39s.
  20 tasks executed, 36 up-to-date. Both JVM and C traces of the queued case
  returned 705 with three unique dispatch keys in either reply order. Compared
  step responses and restored state with JVM fixtures. The core-only path made
  no files. The distribution still uses separate core and runner projects.
- `./gradlew --continue verifyFast :relang-native:managedRunnerTest` passed after additional
  C assertions in 1m04s. 11 tasks executed, 44 up-to-date. The 773 non-ignored sorted path
  and content inputs outside development and specs retained digest
  `fc3f3b5e3ba4fed40aaa99e37a4b050f1495e74973ddef9cac6efd47c301cd03`.
  Core 1573, runner 385 including 26 session tests, LSP 48 and docs 75. No failures,
  errors or skips. JVM conformance 155/155. Both structure audits and 28 Python tests passed.
- The [C client](../../../relang-native/src/test/c/runner.c) uses the generated header
  and production `relang-native/build/native/stepLibrary/librelang.dylib` (27,275,696 bytes,
  previously 19,398,816 locally). `otool -L` lists only system dependencies.
  Checked both APIs in one process with Java environment variables unset, distinct
  handle kinds, another isolate and thread, lifetime, ABI 0/2 refusal, incompatible
  sources and bindings, replayable short reads and result clearing on failed calls.
- The [process harness](../../../relang-native/src/test/c/recovery.py) ran the production
  client after forced exit in the test variant on both sides of 15 journal writes
  across start, polling, cancellation and confirmation. It also interrupted a timer
  after admission and a late receipt after checkpoint replacement. Checked absolute
  deadline and first emission, competing writers, unrelated stores, expired work,
  proof-based retry and no second publication on an uncertain attempt.
- The first late-receipt probe exposed rejection of an identical confirmed reply
  after cancellation. Replaying that receipt now preserves the revision. Changed
  replies still fail. Fixed ambiguous paths, unsupported signal ingress and nested
  malformed reply diagnostics. A missing C length declaration exposed by compilation
  was restored before the integrated runs.

Remaining checks are hosted review and CI, full repository verification and native qualification.
Only macOS arm64 was exercised locally. The ABI runs script inputs, with one uncertain
attempt at a time for live owners. Signal delivery and named module starts remain outside
the managed C interface. No release qualification or Python SDK testing in this increment.

## 2026-12-29 · Recovery, scheduling and thread diagnostics

- On `aa48c14`, `./gradlew --continue verifyNative` passed in 8m57s with 50 native
  tests and 155 native conformance cases. Hosted verification passed. Review
  identified missing recovery guidance, timer visibility and thread diagnostics.
- The C thread diagnostic test failed before the fix. After changes,
  `./gradlew --continue verifyFast :relang-native:managedRunnerTest` passed in
  5m08s, including guest failure after a committed receipt, parked cancellation,
  timer visibility and all process interruptions.
- A new race test failed when an uncertain request hid a competing timer.
  After sharing the scheduling predicate with resume, all 32 session tests passed
  (`./gradlew --continue :relang-runner:test --tests "*.RunnerSessionTest"`).
  Verified a restart while uncertain and an admitted event racing with a poll.
- `./gradlew --continue verifyFast` passed in 3m04s, 11 tasks executed, 34 reused.
  Core 1573, runner 391, LSP 48 and docs 75 with no failures, errors or skips.
  The same 773 inputs retained digest
  `058a36564308ce02f7ead53c52f14197e8f3194e31bcc3dd98769f9d04f79918`.
  Native requalification after the race fix, full checks and hosted review remain pending.

## 2026-12-29 · Final candidate

Same macOS arm64 toolchain. Hosted verification passed for `217a01d`.
The follow-up review confirmed all three fixes and requested guidance for
a failed start. The native guide and RFC now explain when to copy the
diagnostic. The existing `guestFailureBeforeFirstCheckpointLeavesNoExecution`
test covers −6, the original diagnostic, −4 on status and removal of the inbox.

- `./gradlew --continue verifyNative` on `217a01d` passed in 10m58s, 25 tasks
  executed and 32 reused. Input digest unchanged from the preceding fast run.
  Compiled programs 13, interpreter 22, runner 15. Native conformance 155/155.
  Both queued orders returned 705 with three unique keys. All 32 forced exit
  checks passed along with C ABI, recovery, scheduling and reference runner tests.
  Production `relang-native/build/native/stepLibrary/librelang.dylib` measured
  27,292,368 bytes with only system dependencies per `otool -L`.
- `./gradlew --continue verifyAll` on `217a01d` plus the two documentation edits
  passed in 2m19s, 19 tasks executed and 73 reused. Before and after, 773 inputs
  outside development and specs had digest
  `bc5337fc11a3b7a03893c97982491cbe534f53f2ca1933d3493539aeda5ac8a0`.
  Only the native README changed in this digest. Sources, fixtures, build files,
  toolchain, environment and native artifacts match the native run.
  Core 1573, runner 391, compiler 18, LSP 48, IntelliJ 16 and docs 75.
  JVM conformance 155/155. VS Code and Writerside checks completed.
  Gradle skipped the IntelliJ Kotlin configuration diagnostic and three searchable
  options tasks. No JUnit skips, errors or failures in either suite.
- Scope and platform limits from the initial run still apply. No release suite.
  Subsequent tracker edits do not change the tested inputs.
