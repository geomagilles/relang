# 019 — Verification

## 2026-12-29 · Baseline

With the installed JVM CLI on macOS arm64 at `24e6210`, `let x: Int? = none; x != none`
failed with RL2006. Both `x ?? 42` and `x?.n` on a typed optional record produced
RL1001 at the first question mark. The existing types/optional fixture uses match.

## 2026-12-29 · Integration

Base `24e6210` plus 948 inputs, SHA-256
`9c6fe54da587300e44e9c4fee0fcced784ad0a935e3744d7e749a46c67a874b0`.
Hash sorted tracked and non-ignored untracked paths outside development and
specs, each path followed by NUL and the binary SHA-256 of its contents.
Use the link target for symlinks. Local macOS arm64, JDK 21 and GraalVM 25.

- The first focused run with `:relang-intellij:test testVSCodeHost` passed
  23 IntelliJ tests and both unpacked and installed VS Code sessions. The
  same build exposed a regression in ExecutionSelfTest after narrowing a
  String compared with the optional parent ID. Restored that comparison.
- A preliminary verifyFast run tested a just-added shadowing regression
  against older classes and failed. On the integrated inputs,
  `./gradlew --continue :relang-runner:installDist :relang-core:test --tests '*Optional*' --tests '*ExecutionSelfTest' --tests '*ModuleLinkerTest' :relang-lsp:test :relang-docs:checkExamples :relang-runner:test --tests '*.DurableContinuationTest' --tests '*.GoldenRecoveryTest.restoresAnOptional*'` passed with 114 core, 19 runner,
  58 LSP and 115 documentation tests, no JUnit skips in those suites.
- Ten installed JVM CLI probes checked both the original gaps and negative
  controls. Zero skips a dividing fallback. Absent lists skip the predicate,
  present lists still panic on division by zero. A missing field on one
  alternative of a union with Failure now fails statically with RL2010.
  A skipped expression with an invalid operator fails with RL2006.
  OptionalNavigationTypeTest inspects the right-associated tree and the
  precedence of Boolean or. The low-precedence await prefix belongs to 027.
- GoldenRecoveryTest reopens both JSON and protobuf worker snapshots in fresh
  processes. Only 40 and 2 reach the action handler. The result is 42.
  DurableContinuationTest checks effect order including the skipped fallback.
  OptionalExecutionTest reproduced a forged absent local reaching a dispatch.
  Check the slot type proven at the resume point, including copied arguments,
  typed dynamic replies and bindings hidden by a later declaration. A forged
  absence now fails before dispatch. The original state resumes normally.
  The same persisted keys and value codecs apply.
- Loop analysis remains conservative about assignments in potentially skipped
  expressions, except when the left side is a known present scalar literal.
  Effectful map arguments follow in 021 and captured writes in 045.
  Native qualification is scheduled once at 025 by maintainer request.
- `./gradlew --continue verifyFast` passed in 8m04s. Gradle executed 12 tasks
  and reused 34. The digest above matched before and after the run. All 197
  JVM cases, 13 adapter checks, 43 Python unit tests, 1,913 core, 529 runner,
  58 LSP and 115 documentation tests passed. No JUnit skips in those suites.
  Full verification follows review.

## 2026-12-30 · PR #82

Over `d3de022`, 948 inputs, SHA-256
`88ad4dfbba7a973a48e53bd9fa1fbd8f05ca48da8bd5761e675f73f22d69fec2` before and after.
Repeated the integration command with 124 focused core, 19 runner, 58 LSP
and 115 documentation tests, no failures or skips in these suites.

- An implicit traversal item now uses the same declaration range during
  analysis and lowering. A forged absent item fails validation in any, all
  and find. Explicit bindings and ordinary resumption also pass.
- Eager equality passes on facts from its right operand. The CLI reproducer
  returned 42 and 0 after previously failing with RL2006. A skipped fallback
  still cannot prove presence and the negative control reports RL2006.
- Three regressions failed before the loop correction. Two unmodified checkpoints
  failed validation after a break bypassed the condition. Both now resume with
  result 7. The checker rejects an unguarded addition and returning the absent
  local as Int while retaining the proof for an unrelated binding.

## 2026-12-30 · Full verification

Reviewed revision `0ea299012ee4af378bde71a4972337dd50fae195`, macOS arm64,
JDK 21, GraalVM 25 on PATH. The preceding 948-input digest matched before and
after verification. The closing commit changes development records only.

- `./gradlew --continue verifyAll` passed in 10m09s. Gradle executed 34 tasks
  and reused 59. Both unpacked and installed VS Code hosts exited 0.
  IntelliJ packaging, TextMate, examples and Writerside passed. Gradle skipped
  the conditional Kotlin configuration check and searchable-options tasks.
- The six build/test-results/test suites reported 1,923 core, 529 runner,
  18 compiler, 58 LSP, 23 IntelliJ and 115 documentation tests. No JUnit
  failures or skips. All 197 JVM conformance cases, 13 adapter checks, 43 Python
  unit tests, both structure audits and 22 audit and workflow tests passed.
- Native qualification remains scheduled for 025 by maintainer request.
  No native run, release, migration or automatic hosted CI was attempted.

## 2026-12-30 · Review of the closing records

The review of `56289de` identified a gap in the captured traversal receiver.
The preceding full result applies to `0ea2990` only. Reopened 019 pending
review and a fresh full run. Revised 948 inputs, SHA-256
`0213f1e4427eff305229e63b5fc2048aab27a38bd0a6206181a7b278bccffcaa` before and after.

Repeated the integration command. All 127 focused core, 19 runner, 58 LSP
and 115 documentation tests passed with no skips. Two failing cases reproduced
acceptance of an absent captured list inside a suspended predicate. The
original optional local may be absent, but both a named and a computed
receiver must retain the captured list. Both resume twice and return true.
A third regression caught an intermediate change that discarded the checked
type of a dynamic argument. Its forged absence is rejected and the genuine
argument resumes with 40.

## 2026-12-30 · Full verification after the traversal fix

Reviewed revision `23e36fd1d8fa178beea9d303b7a4cfe87bf4b470`, macOS arm64,
JDK 21, GraalVM 25 on PATH. The preceding 948-input digest matched before and
after verification. The closing commit changes development records only.

- `./gradlew --continue verifyAll` first failed solely in the unpacked VS Code host
  after 8m25s. The host exited 1 without a specific failed assertion. The
  cause is undetermined. Repeating the same command with unchanged inputs
  passed in 3m08s. Gradle executed 14 tasks and reused 79. Both unpacked and installed VS Code hosts exited 0.
  IntelliJ packaging, TextMate, examples and Writerside passed. Gradle skipped
  the conditional Kotlin configuration check and searchable-options tasks.
- The six build/test-results/test suites reported 1,926 core, 529 runner,
  18 compiler, 58 LSP, 23 IntelliJ and 115 documentation tests. No JUnit
  failures or skips. All 197 JVM conformance cases, 13 adapter checks, 43 Python
  unit tests, both structure audits and 22 audit and workflow tests passed.
- Native qualification remains scheduled for 025 by maintainer request.
  No native run, release, migration or automatic hosted CI was attempted.
