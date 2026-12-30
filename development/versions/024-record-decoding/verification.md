# 024 — Verification

## 2026-12-30 · Baseline

The installed JVM CLI on 2081c33 rejected both `({ "id": 7 }) as User`
and `json("{}") as? User` for a record with an Int field (RL2022).
A handle-bearing record was also rejected, as required.
The 3195b86 specification tree matches the base.

## 2026-12-30 · Focused checks on macOS arm64

- JDK 21, GraalVM 25 on PATH. `./gradlew --continue :relang-core:test --tests '*.RecordDecoding*' --tests '*.ModuleLinkerTest' :relang-runner:installDist :relang-lsp:test :relang-intellij:test testVSCodeHost`
  passed in 1m15s with IntelliJ and both VS Code hosts. Six new JVM cases
  passed, including a linked alias, strict and optional mismatches, fields
  above 64 bits, overflow and signed underflow after suspension.
- `./gradlew --continue :relang-core:test --tests '*.RecordDecoding*' --tests '*.StepProgramTest' :relang-docs:test :relang-runner:test --tests '*.WorkerPanicTest' --tests '*.GoldenRecoveryTest.restoresRawJson*' --tests '*.DurableContinuationTest.restoresRawJson*' :relang-runner:installDist`
  passed in 34s. The worker process was terminated before and after the
  terminal write in JSON and protobuf. A verified receipt survives, the
  original panic ID and redacted detail survive reopen, and the speculative
  send stays unpublished. WorkerPanicTest rejects unexpected and missing
  details, malformed paths and incompatible locations. Matching-build
  checks remain in StepProgramTest. Roll back with matching binaries and
  state. There is no migration or cross-version run.
- Independent review reproduced a stack overflow when traversing 8,000
  linked declarations and an incorrect RL2022 hint for a list target.
  The descriptor now walks declarations iteratively. A recursive result
  20,000 levels deep also overflowed during encoding. Step checks now
  enforce the transport depth before recursive encoding. Gson already
  rejects unpaired surrogates. Added tests for those and for valid pairs
  after recovery. Repeating the previous command with `:relang-lsp:test`
  passed in 34s with 80 core, 26 runner, 138 documentation and 59 LSP
  tests. Gradle tracks the new editor fixture.
- `sh relang-python/check.sh unit` passed 49 tests. A follow-up regression
  first accepted a foreign field in the managed panic projection. After
  checking the exact field set all 49 passed. CheckReference now inspects
  the committed record detail after restart. Its execution and installed
  wheel tests are deferred to [025](../025-transfer-boundary/plan.md).

## 2026-12-30 · Fast gate

The first `./gradlew --continue verifyFast` compiled the core before
the empty-container depth fix and the runner tests after it. Both new
boundary cases failed. With matching sources, empty containers that require
an extra wrapper at depth 100 fail before commit and scalar absence survives
reopen. The managed runner preserves receipts without sending speculative
commands when a result, saved local or request is too deep.

The repeat passed in 7m39s, 24 executed tasks and 22 up to date. All 228
JVM cases, 13 adapter checks, 49 Python tests, 2,056 core and 556 runner
tests passed. The digest over 1,034 inputs outside development and specs
matched before and after, `a9e6159981c03225169ffa4605d127658b48b673d5b8dd9f515eb688d1420096`.
Full verification follows hosted review.

## 2026-12-30 · Full verification

Reviewed revision `f94f50f4fb6470d05d4e1d0dedc36183278e2877`, macOS arm64,
JDK 21, GraalVM 25 on PATH. The preceding 1,034-input digest matched before and
after verification. Both hosted reviews cleared the implementation. Neither
review reported an outstanding issue. The closing commit changes development records only.

- `./gradlew --continue verifyAll` passed in 3m32s. Gradle executed 32 tasks
  and reused 61. Both unpacked and installed VS Code hosts exited 0.
  IntelliJ packaging, TextMate, examples and Writerside passed despite the
  XDG_RUNTIME_DIR warning. Gradle skipped the conditional Kotlin configuration
  check and searchable-options tasks.
- The six build/test-results/test suites reported 2,056 core, 556 runner,
  18 compiler, 59 LSP, 27 IntelliJ and 138 documentation tests. No JUnit
  failures or skips. All 228 JVM conformance cases, 13 adapter checks, 49 Python
  unit tests, both structure audits and 22 audit and workflow tests passed.
- Native qualification remains scheduled for 025 by maintainer request.
  No native run, release, migration or automatic hosted CI was attempted.
  The installed wheel and external consumer remain part of 025.
