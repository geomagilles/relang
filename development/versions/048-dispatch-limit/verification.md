# 048 — Verification

## 2027-01-02 — Baseline

On macOS arm64 with JDK 21 at `3d063a94`, a mapped list of two echo requests
rejected `.concurrency(1)` at 1:51 with RL2010. The pinned §6.10 is unchanged
on the target. Use linked HTTP bindings and current collection syntax.
[045](../045-immediate-map/verification.md) supplied the immediate traversal.
[039](../039-http-action/verification.md), [041](../041-approval-signals/verification.md)
and [042](../042-spawn/verification.md) cover the included and excluded operations.

## 2027-01-02 — Integration and review

On the same working tree, `./gradlew --continue :relang-core:test --tests '*DispatchLimit*' --tests '*SequentialRequestsTest' --tests '*StepProgramTest' --tests '*StepClosedTest' --tests '*EngineReplayTest' :relang-runner:installDist :relang-runner:test --tests '*DispatchLimit*' --tests '*.RunnerSessionTest.dispatchLimit*' --tests '*.ManagedProtocolTest.projectsOnlyNewIntentsInBothReplyOrders' --tests '*.GoldenRecoveryTest.replaysEveryQueuedEchoOrder' :relang-worker:test --tests '*WorkerTransitionTest' :relang-lsp:test`
passed 202 core, 19 runner, 19 worker and 63 LSP tests. Both JSON and
Protobuf replayed [the four requests](../../../conformance/events/dispatch-limit/program.re)
in three orders. Each had four distinct commands and returned 1934.
The second request can fail before the first returns and immediately
admit the fourth. The fallback stays behind the first wait.
The database worker saved a queued operation without an outbox intent
and emitted it once after restart.

- [Worker operations](../../../relang-docs/topics/reference-operations.md#limiting-a-batch-of-actions)
  covers the linked HTTP example, exact large limits, empty lists and a
  fractional argument. [Step commands](../../../relang-docs/topics/reference-step.md#dispatch-admission)
  shows the refill. All four new examples passed in 387 documentation
  tests. `pythonTest` passed 74 cases. `testVSCode` and LSP passed after
  replacing an invalid typed generic request in the editor fixture.
- CLI collections/dispatch-limit returned true. Diagnostics returned 42
  with RL2032 at 4:11 and RL2033 at 8:5. The warning proof is conservative
  across arbitrary control flow and reassignment.
- Independent reviews covered language semantics, diagnostics, host
  integration, compatibility, tests and documentation. Fixed stack overflow
  on a long alias chain, missed committed requests, escaped helper results
  and warnings on skipped optional arguments, canceled timers, synchronous
  URL validation and waits before a singleton request.
- Reproduced missing admission after an early standalone reply and stale
  queued state on late refill at the exact snapshot budget. Both cases
  passed after the standalone host tracked the pending wait and the step
  response included the updated settlement ledger. Added regression checks
  for an idle resume and late standalone success.
- The initial fast passes caught the stale compiled product version assertion
  and included new regression tests against earlier main classes. Corrected
  the assertion to require step/20. Rebuilt and passed
  `./gradlew --continue :relang-core:test --tests '*DispatchLimit*' --tests '*SequentialRequestsTest' --tests '*StepClosedTest'` and the focused
  `OrderedProductTest`. See [RFC 039](../../decisions/039-dispatch-limits.md).

## Native qualification

UNVERIFIED through 049. Run `./gradlew --continue verifyNative` on the reviewed
combined candidate, including runnerTest, dispatch-limit conformance and
the deferred [045](../045-immediate-map/verification.md#native-qualification),
[046](../046-filter-predicates/verification.md#native-qualification) and
[047](../047-fold-sort/verification.md#native-qualification) cases.

## 2027-01-02 — Fast verification

`./gradlew --continue verifyFast` passed in 17m 30s with 4,154 JUnit
tests, no skips and 289 JVM conformance cases. Claude review, packaged
hosts, Writerside and `verifyAll` remain open.

After integrating 087 from `b6844eb5`, independent review confirmed
signal handling and queued action validation. The affected checks
`./gradlew --continue :relang-worker:test verifyExecutionGraph :relang-docs:test :relang-docs:checkExamples` passed with
181 worker tests and 387 documentation tests. An unsupported queued
member prevents the first intent from reaching the outbox.

[Claude review](https://github.com/geomagilles/relang/pull/138#discussion_r5120378517)
identified missing queue timeout guidance. The guide now explains the two
5 ms deadlines. Independent recheck and
`./gradlew --continue :relang-docs:test :relang-docs:checkExamples :relang-core:test --tests '*.StepDispatchLimitTest.clockCanExpireAQueuedActionWithoutEverAdmittingIt'`
passed.

## 2027-01-02 — Reviewed candidate

[Claude confirmed the fix](https://github.com/geomagilles/relang/pull/138#pullrequestreview-6587764781)
on `7b999cc629259f5c502aac339b0c91aff0395558` against `b6844eb5`.
On macOS arm64 with JDK 21, `./gradlew --continue verifyAll` passed
in 7m 22s. The resulting reports include 4,235 JUnit tests (zero
skips, failures or errors), including 181 worker tests, and 289 JVM
conformance cases. Gradle reused unchanged tasks. Both VS Code modes,
packaged IntelliJ and the Writerside build passed. The 181 inspections
reported no warnings or errors. Both archives passed integrity checks.
IntelliJ optional configuration and searchable options tasks were skipped.
TextMate uses its grammar suite. Native has no standard test sources and
remains on the combined hold above. No release qualification was requested.

[RFC 039](../../decisions/039-dispatch-limits.md) accepted after review
and compatibility checks. Canonical contract 08 and 10 references remain
maintainer work. The next increment handles overlapping groups and
inspection. Specification fingerprint, history and range remained clean.
