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
