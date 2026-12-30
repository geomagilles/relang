# 068 — Verification

## 2026-12-30 — Review candidate

Linux x86-64 on ReLang Cloud, JDK 21, Node 24, activated via
`source /workspace/relang-env/activate`. Target `67c5ef7` includes 067.
No drift under specs from `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`.

- The installed launcher rejected `var total = 10; total += 2; total` with RL1001
  before the change. It now returns 12. The five updates in adjust return 2.
  Integer division by zero underlines both characters of `/=` at 2:7.
- During implementation, `./gradlew --continue :relang-core:test --tests '*CompoundAssignment*' --tests '*StatementBoundary*' --tests '*IntegerAccountingTest'`
  passed 61 tests after switching the constant rejection case from a script to a module.
  This covers truncation, remainder, time scaling, exact integers, binding domains,
  return boundaries, interrupted arithmetic and the optimized update's resource limit.
- `./gradlew --continue :relang-runner:test --tests '*CompoundAssignmentRecoveryTest' --tests '*GoldenRecoveryTest.replaysEveryQueuedEchoOrder' --tests '*ManagedProtocolTest.projectsOnlyNewIntentsInBothReplyOrders' --tests '*LauncherProcessTest.replaysEventsAcrossLauncherRestarts' --tests '*DurableContinuationTest.compoundUpdateKeepsTheOriginalOperandAndRunsEachEffectOnce' :relang-lsp:test --tests '*ReLangLspSessionTest'`
  passed 10 runner and two LSP tests. **068-R1** retained 10 alongside the current
  local 40. A single event carrying 3 produced 13. Replaying it left the compiled
  JVM step state unchanged. Early return preserved 40. The JSON and Protobuf
  worker runs restarted on both sides of the checkpoint, with one command,
  one observation and byte-identical committed state after duplicate delivery.
  The effect trace also matched uninterrupted execution.
- After pointing the dynamic result guard at the operator, `./gradlew --continue verifyFast`
  passed on the inputs committed as `5ec839bc31938b828357ca3ea85c7d8465b5a3ed`
  (26 tasks executed, 21 up-to-date). All 235 JVM conformance cases passed, including
  variables/compound-assignment, diagnostics/compound-zero and durability/compound-assignment.
  XML reports show 2,153 core, 576 runner, 142 documentation and 59 LSP tests,
  no failures or skips. Python, TextMate and VS Code client checks passed.
- Independent review confirmed the fixture correction and no outstanding findings.
  Lowering uses the existing binary operation, saved operand and checked store.
  The compiler and DurableRoot already handle these operations, including UpdateLocal.
  No persisted invariant changed. Native and release suites are outside this request.
  Hosted review and full verification including packaged editors and Writerside remain pending.

## 2026-12-30 — Integrating 026 and validating saved panics

- On reviewed `5210ad4` the full cloud verification block passed 94 tasks,
  235 conformance cases, both hosts and 181 Writerside inspections. Log in
  `/workspace/relang-verification.hqPYr3yW/full.log`. Superseded by the merge of
  026 into main during verification. The combined candidate requires another full run.
- Integrated `c15de907249e8f437c0aec07697ef65b74e5bffd` in `e4d611c` without
  specification drift. Preserved 026 failure handling and sequenced both editor
  checks. `./gradlew --continue :relang-core:test --tests '*CompoundAssignment*' --tests '*StatementBoundary*' --tests '*IntegerAccountingTest' :relang-runner:test --tests '*CompoundAssignmentRecoveryTest' --tests '*DurableContinuationTest.compoundUpdateKeepsTheOriginalOperandAndRunsEachEffectOnce' :relang-lsp:test --tests '*ReLangLspSessionTest'` passed.
- Independent re-review found that reopening a valid compound zero-divisor
  panic rejected its full operator span. Reproduced three compiled step
  failures and two worker failures on `e4d611c` with the tests in this commit.
  Validate the actual strict binary or compound token as required by
  [RFC 010](../../decisions/010-panic-record.md). This preserves the existing
  panic identity, code, fields and source-span contract. A truncated operator
  remains invalid.
- `./gradlew --continue :relang-core:test --tests '*CompoundAssignment*' --tests '*GuestPanicTest' --tests '*StepProgramTest' :relang-runner:test --tests '*WorkerPanicTest' --tests '*CompoundAssignmentRecoveryTest'`
  passed 146 core and 35 runner tests with the fix, no skips. Both JSON and
  Protobuf workers reopened the panic. Independent re-review cleared the fix.

## 2026-12-30 — Full verification with 026

[PR #96](https://github.com/geomagilles/relang/pull/96) review 6563988308 cleared
`eefd2a4fcfaaa08050719931ebc8da621eaefa59` against `c15de90`. On this clean
revision the cloud verification block ran
`xvfb-run -a ./gradlew --continue --no-build-cache --rerun-tasks verifyAll`
with Temurin 21.0.13, Node 24.22.3 and Docker 29.9.2. All 94 tasks executed
in 41m23s. Log in `/workspace/relang-verification.n2o6yrOn/full.log`.

- All 236 JVM conformance cases passed. JUnit reports show 2,189 core, 595 runner,
  19 compiler, 144 documentation, 59 LSP and 30 IntelliJ tests with no skips or failures.
  The compiled JVM step, fresh-process recovery, worker panic and interruption cases passed.
- The VS Code harness completed with both the unpacked and installed VSIX extension.
  Initial LSP connection warnings preceded configuration of the test port.
  Both runs completed diagnostic and tokenization assertions. The packaged IntelliJ
  plugin ZIP and host tests passed. Gradle skipped the conditional Kotlin configuration
  error task and three disabled searchable options tasks, which are outside the test suites.
- Writerside passed 181 inspections without errors or warnings. The rendered syntax
  page in webHelpRL2-all.zip includes the compound assignment section.
- The final records change no tested inputs, build configuration, toolchain or artifacts.
  Native qualification and release checks were outside this request.

## 2026-12-30 — Language Guide integration

Reviewed the local merge of `6b6d6ba` with `main` at `3d0aea7`, including
the resolved guide index and the following chapter and example changes.

- [Compound assignment](../../../relang-docs/topics/reference-bindings.md#compound-assignment)
  covers the five tokens, mutable targets, diagnostic locations, write tracking,
  type compatibility, truncation and panic behavior. The [operator chapter](../../../relang-docs/topics/reference-operators.md#precedence-and-evaluation)
  explains grouping. In [bindings](../../../relang-docs/examples/bindings/),
  `compound-arithmetic.re` returns 2, `compound-mixed.re` reports RL2006,
  `compound-fraction.re` returns 10.5 and `compound-scale.re` returns 10ms.
- [Evaluation across a wait](../../../relang-docs/topics/reference-bindings.md#evaluation-across-a-wait)
  distinguishes the saved operand from the live binding. `compound-saved.re`
  resumes to 13 and `compound-early-return.re` returns 40. The recovery tests
  separately exercise restart and duplicate delivery.
- [Block results and return](../../../relang-docs/topics/reference-source.md#block-results-and-return)
  distinguishes a bare return from a same-line assignment or declaration.
  The first run exposed an incorrect expectation in `compound-return-error.re`.
  The corrected example checks RL1002 at the statement boundary.

`./gradlew --no-daemon :relang-core:test --tests '*CompoundAssignment*' --tests '*StatementBoundary*' :relang-runner:test --tests '*CompoundAssignmentRecoveryTest'`
passed 54 core and four runner tests. `./gradlew --no-daemon --continue verifyDocs`
passed 260 documentation tests including 231 Writerside cases. All 181 inspections
passed without warnings or errors. Checked the seven rendered examples and 305
internal links across 43 pages. This documentation pass did not rerun full,
native or editor host verification.
