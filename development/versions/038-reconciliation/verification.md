# 038 — Verification

## 2026-12-31 UTC — Provider reconciliation

Implementation `24221c7287b6e7a3fed2c353adb20fb4720f4585` on
`19715d5014451622e6f98634031d8127902037a6` after 037 and 040.
Compared the pin `2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8`
with main for §§3.3 and 9.1–9.4. Keep current policy precedence and
explicit events under 075. This changes host execution and restore
only. Existing syntax, name resolution, typing, lowering, diagnostic
locations, tokens and editor features remain applicable without changes.
See [RFC 022](../../decisions/022-reconciliation.md) for identity,
conflict, binding, evidence, compatibility and rollback decisions.

### Acceptance and RFC 007

- ReconciliationTest initially hit OutcomeUnknown on the second send.
  StepReconciliationTest initially lost the timer winner and settled an
  uncertain deadline. Both now preserve a ready caller until all lost
  replies are reconciled. The worker buffers a separate signal and lets
  the resumed caller withdraw first. Repeat external ingress in 041 and
  slot refill when groups exist in 048.
- ReconciliationTest covers forged attempt history, stale senders,
  late and re-signed replies, cancellation plus expiry, successful closure
  just before or after a deadline, safe retry and all four closure types
  with a reserved success. RunnerSessionTest checks prior attempts and
  duplicate proof. QueuedWorkerRecoveryTest separates sends, effects and
  acknowledgements. GoldenRecoveryTest.commitsTheBoundFailureAndBackupTogether
  checks the 028 fallback after a verified failure.
- PaymentWorkerTest.queuedDeadlineCannotOvertakeAnUncertainPayment
  preserves the earlier ledger prefix through migration, rejects an
  invalid conversion and compares confirmation with fenced timeout.
  Verified payment exhaustion needs the actual family error. WorkerQuotaTest
  checks retained receipts, independent blockers and oversized late outcomes.
- The reference runner uses a trusted adapter. No live provider or
  permission to repeat is assumed. A temporary JVM StepWire adapter
  exercised CheckReference reconciliation, retryAfterFence, fencedVerdicts,
  CheckJournal and CheckManifest crash phases. Late oversized evidence
  archives one diagnostic. Closure commits reserved outcomes even behind
  a pending tick. Original input ordinals survive. EventScenario direct-race
  and LauncherProcessTest passed across JVM process replacement.

### Reviews and documentation

All five independent perspectives cleared after rechecks. Reproduced
acceptance of an unfenced runtime timeout as an ordinary reply in both
engines. New regressions pass after sharing the verdict guard. Also
required committed control on parked waits, checked senders and deadlines
before publication and corrected closed-owner settlement and diagnostics.

The [lost reply example](../../../relang-docs/topics/reference-step.md#reconciling-lost-replies)
runs four events with a discarded command. See [retry](../../../relang-docs/topics/reference-recovery.md#retrying-a-command-safely),
[caller ordering](../../../relang-docs/topics/reference-recovery.md#when-the-caller-can-continue),
[fallback](../../../relang-docs/topics/reference-failures.md#choosing-a-fallback)
and [state](../../../relang-docs/topics/reference-state-format.md#reconciliation-state).
checkExamples and the focused core, worker, quota, payment, session,
journal, golden recovery and launcher suites passed.

### Standard verification

macOS arm64, isolated indexed inputs excluding three unrelated untracked
example paths. `./gradlew --no-daemon --continue verifyFast` passed twice.
Final run 13m 11s, 25 tasks executed, 23 up to date. 2412 core, 824 runner,
345 documentation, 275 JVM conformance and 61 Python cases passed.
Full verification, packaged editors and Writerside pending review.

## Native qualification

UNVERIFIED through 044. Run verifyNative on the reviewed endpoint.
Include EventScenario direct-race on native interpreter and compiled
standalone, shared library, C and reference runner journal and manifest
restarts, bytecode and the installed Python race reconciliation test.

## 2026-12-31 UTC — Review of a137cd2

Reproduced both [review findings](https://github.com/geomagilles/relang/pull/116#pullrequestreview-6579148613)
in the reference host. A failed or panicked owner now retires a fenced,
unsent retry with one cancellation. Successful closure still preserves
surviving work. A repeated deadline or cancellation verdict ignores
superseded exhaustion data. Additional red tests confirmed inconsistent
duplicate generic failures and missing duplicate payment evidence.
Only a payment failure selected by exhaustion requires the identical
provider failure on replay.

CheckReference unsuccessfulRetryClosure, displacedExhaustion,
retryAfterFence, fencedVerdicts and reconciliation passed through
the temporary JVM StepWire adapter. Reuse verifyFast because only
external reference Java files and this record changed. The host sources
are inputs to runnerBuild and runnerTest at 044. Full checks remain
pending on the reviewed candidate.

## 2026-12-31 UTC — Fresh-process evidence correction

The earlier direct-race launcher check passed without exercising its
reconciliation loop. The final resume contained zero new commands.
Use the command-emitting response and require two commands up front.
LauncherProcessTest.replaysEventsAcrossLauncherRestarts passed in 39s
with both confirmations now delivered in separate processes. The first
kept the original wait and winner. The second returned 42. The affected
independent recheck cleared. Repeated verifyFast passed in 12m 35s
on indexed inputs `7f460b5b425386538c8a1f9f7d0f8f0c991ebed565f53e2dd5f5263288163878`.

## 2026-12-31 UTC — Reviewed full verification

[PR 116](https://github.com/geomagilles/relang/pull/116) cleared review at
`cb49fbcccc8041b928b088d228d6b70706bc23cd`. Same indexed inputs as the
corrected fast run. `./gradlew --no-daemon --continue verifyAll` passed
in 4m 37s, 32 tasks executed and 63 up to date. No skipped or failed
JUnit cases across core 2412, runner 824, compiler 19, docs 345, LSP 63
and IntelliJ 40. Reused the packaged IntelliJ test result. TextMate and
the installed VSIX host passed. Docker Writerside passed 181 inspections
without warnings. Optional Kotlin configuration and searchable options
skipped. Empty native and TextMate JVM test tasks have no sources.
Dedicated editor tasks cover TextMate. Native remains deferred.
Skill, roadmap and specification audits passed. Only development records
changed after verification.
