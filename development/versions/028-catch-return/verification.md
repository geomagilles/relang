# 028 — Verification

## 2026-12-30 — Implementation

Started from `04070f3f564a2b9d348ac3017ebccc7f5917afb0` after #98 and #99.
The 028 pin retains the same early return and failure identity rules.
The newer optional projection rules are for 029. On macOS arm64 with
GraalVM CE 25.0.1, the new chain in `FallibleSyntaxTest` failed before
the grammar change. All 18 parser cases then passed. All three new
`CatchReturnTypeTest` tests failed before handler typing.

### Focused verification and independent review

The working changes above the merged base use Corretto 21.0.6 for tests,
Node 24.22.1 and Python 3.13.9. No change to snapshot layout or the
persisted type vocabulary was needed. Lowering uses the existing local
slots, result checks, branches and return instructions.

- `:relang-core:test` with FallibleSyntaxTest, CatchReturnTypeTest,
  FallibleDefaultTypeTest, StepProgramTest and BytecodeBackendTest checked
  both forms, inferred and declared returns, source ranges, successful
  absence and rejection of an invalid saved binding.
- `:relang-runner:test` with GoldenRecoveryTest, DurableWorkerTest,
  ManagedTransitionTest, WorkerTransferTest, SignalBudgetTest and
  RunnerSessionTest passed 268 tests. Both codecs preserve the original
  failure in resumed handlers. The two queued orders produce 705.
  Failure skips later arithmetic and dispatch. An uncertain reply
  does not invoke a handler.
- `:relang-lsp:test --tests '*.ReLangLspSessionTest'` exposed a split
  at an expression-bodied declaration. The fix rejects a same-line operand
  with RL1002. Both protocol tests passed including UTF-16 hover over
  the failure binding. Two isolated grammar copies matched after changing
  the source between runs.
- The initial JVM conformance run picked up a stale RL1001 expectation
  and a concurrent launcher replacement. With RL1002 and an uninterrupted
  installation, all 246 cases passed.
- Independent reviews covered semantics, compiler and diagnostics,
  recovery and hosts, documentation and editors, test coverage and
  maintainability. Rechecks cleared the grouping regression for ungrouped
  suffixes and subtraction, the propagation examples and missing deferred
  native cases. See [coverage by chapter](plan.md#language-guide-coverage).
  The guide's failure chapter now checks bound-handler.re, propagate.re,
  metadata.re, result-contract.re and return-operand.re. Related tutorial,
  suspension, precedence and host guidance use the same return rule.

## Pending native qualification

UNVERIFIED for 028 until all 026–036 merges. Run `./gradlew --continue verifyNative`
on the merged 036 revision, including propagation, bound handlers, suspended
recovery and queued replies. Include the installed wheel and external consumer.

## 2026-12-30 — Pre-publication

The initial aggregate could not launch npm from a reused daemon.
`./gradlew --no-daemon --continue verifyFast` passed on the working changes.
Reports include 2,236 core, 612 runner, 59 LSP and 277 docs tests, all
without failures or skips. The rerun reused unchanged JUnit outputs.
All 246 JVM cases, 54 Python tests, 13 adapter checks, two tokenizer
tests, VS Code lint and compilation passed. Local skill and roadmap
checks and 24 audit tests passed. Full verification, Writerside,
packaged editor checks and current-head PR review remain pending.

## 2026-12-30 — Diagnostic review on 17eb206

Both review points reproduced. The separator hint could turn a successful
result into a discarded statement. The generic return and redundant
fallback hints omitted local recovery. Added exact help assertions for
`catch-return-value`, `catch-return-type` and `catch-return-chain`.
All three failed on 17eb206 and passed after the fixes against the installed
JVM launcher. Independent rechecks clarified the infallible backup case.
`./gradlew --no-daemon --continue :relang-runner:installDist :relang-core:test :relang-lsp:test :relang-docs:test`
passed on the updated working changes. Runtime behavior is unchanged.

## 2026-12-30 — Diagnostic contexts on a83da0a

Reproduced both follow-up findings on a83da0a. A misplaced value in
parentheses got generic deletion help and a following declaration got
replacement help. After the fix, all five `catch-return-*` cases passed
on the installed JVM launcher, including grouped values and statements.
The separate statement correction returned 9. Both grouped recovery
corrections returned 8 for input 7. The same Gradle command as the prior
review passed, including 37 parser tests. Affected independent reviews
cleared the changes. The guide names the precise `catch return 0` example
because a minus or opening bracket can instead start a tighter operator.

## 2026-12-30 — Nested recovery diagnostics on 9e409ef

All seven new nested examples failed on 9e409ef. A grammar recovery
alternative now preserves the enclosing syntax during prediction and
reports the misplaced value directly. The listener workaround was removed.
All 45 FallibleSyntaxTest cases, the five JVM diagnostic fixtures, the
core, LSP and docs suites and independent rechecks passed. Controls cover
conditions, adjacent match arms and newline-separated statements.

## 2026-12-30 — Multiline diagnostics on 50f2aaa

Reproduced generic errors for a missing delimiter on the next line in
a list, a grouped operand and a call. Returning control to the enclosing
rule restored the expected comma or closing delimiter in all three cases.
All 48 parser tests and the five existing diagnostic fixtures passed,
as did core, LSP, docs and the affected independent reviews.

## 2026-12-30 — Full verification on d696e6b

[PR #100](https://github.com/geomagilles/relang/pull/100) had no remaining
findings on `d696e6b1dc4b2e5c06c3c9b9127434d6d603f335`. All six threads
were resolved. The clean implementation passed
`./gradlew --no-daemon --continue verifyAll` in 13m 42s on macOS arm64
with the same toolchains as above and Docker 29.10.2.

- JUnit reports show 2,261 core, 612 runner, 19 compiler, 59 LSP,
  277 documentation and 31 IntelliJ tests with no skips or failures.
  All 249 JVM conformance cases, 13 adapter checks, 54 Python tests,
  two tokenizer tests, VS Code lint and compilation passed.
- The installed VSIX host exited successfully. The packaged IntelliJ
  ZIP passed integrity inspection and its unpacked plugin ran in the
  test IDE. The Kotlin configuration check and three conditional
  searchable-options tasks were skipped. No required check was skipped.
- Writerside passed 181 inspections without errors or warnings.
  Inspected the rendered failures, operators and suspension chapters in
  `webHelpRL2-all.zip` and the bound handler example. The [coverage
  review](plan.md#language-guide-coverage) and both compliance tables
  include the current evidence and the remaining optional unwrap work.
- Only development records changed between this run and 0b6f005. The [native
  hold](#pending-native-qualification) remains in force.

## 2026-12-30 — Bound handler crash coverage on 0b6f005

Review identified a missing JVM fault injection case in §9.1. The earlier
fresh-process tests exited normally between events. Added a test on top of
0b6f005 without changing production code. Ran
`./gradlew --no-daemon :relang-runner:test --tests "*.GoldenRecoveryTest.commitsTheBoundFailureAndBackupTogether"`.
Both parameterized tests passed. For JSON and Protobuf, a child JVM
halted with code 86 immediately before and immediately after checkpoint
publication. Recovery retained the original failure binding and one backup
operation. Replaying the same receipt kept the revision unchanged.
Completing the backup returned the original failure. Independent recovery
and test reviews cleared these assertions. Updated full verification is
pending on the reviewed test change.

`./gradlew --no-daemon --continue verifyFast` passed again, including
the expanded JVM recovery suite and all 249 JVM conformance cases.

## 2026-12-30 — Renewed full verification on 87eb44d

After review cleared the crash test, the clean candidate
`87eb44d5c0e0fa237d1487b68bf14e15e05ef964` passed
`./gradlew --no-daemon --continue verifyAll` in 4m 54s. All seven review
threads were resolved. Only GoldenRecoveryTest and development records
differed from d696e6b. Production, fixtures, documentation inputs, Gradle
configuration, toolchains and environment matched the prior full run.

- Gradle reused the expanded 614 runner tests from the preceding fast
  pass. Other matching reports covered core (2,261), LSP (59), docs (277),
  compiler (19) and the packaged IntelliJ plugin (31). No JUnit failures
  or skips. The four conditional IntelliJ tasks were skipped as before.
- The installed VSIX host, 249 JVM conformance cases, 54 Python tests,
  13 adapter checks, two tokenizer tests, lint and compilation passed.
  Writerside rebuilt the site with 181 inspections and no errors or
  warnings. Confirmed the bound handler in the rendered failure chapter.
- No required standard check was skipped. Native execution remains
  UNVERIFIED under the [same hold](#pending-native-qualification).
  The subsequent update only changes development records.
