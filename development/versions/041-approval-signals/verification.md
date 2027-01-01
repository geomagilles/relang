# 041 — Verification

## 2027-01-01 UTC — Durable approval signals

Implementation `45c8c4449b683dd971cbc5494ab214061d04b3c2` from
`7952f285c8cec59a4c149afc442141e8f2f00313` after 038.
Used the [041 pin](README.md) and [RFC 024](../../decisions/024-signals.md).
The signal proposal is unchanged against main. Existing syntax, checker,
lowering and editor support for signals, typed constructors and timers
apply without changes. StepValidator previously rejected receive as
worker-only. The first JVM probe reproduced that rejection.

- StepSignalTest and StepProtocolTest cover deferred starts, a 24h race,
  approved and declined results, withdrawal, OrFailed, FIFO, late duplicate
  acknowledgements, target and tag rejection, panic replay and command order.
  ApprovalProcessTest runs a fresh JVM for each event including escalation.
- ApprovalSignalTest and ModuleLauncherTest check the worker and explicit
  CLI events, constructor spelling, early storage, closure and crash points.
  Both worker codecs release the losing wait on closure. Corrected four
  initial assertions that expected a failed handle instead of Release.
  ReconciliationTest and CheckReference repeat 038 with another channel
  buffered while a charge is uncertain. After restart the timer winner
  withdraws the old receive before the new one can consume.
- SignalBudgetTest and StepSignalTest reject a nested 2¹⁰⁰ against 64 bits
  before admission. Reopen with the saved profile and reuse the ID with
  42. The direct transition originally missed this preflight. The 005 tag
  mismatch also leaves the ID available. CheckReference exercised qualified
  signals and publication crashes among 14 JVM probes using a temporary
  Java 25 StepProgram and StepWire adapter.
- Five independent review perspectives cleared. Reproduced and corrected
  swapped same-channel receipts after closure and a missing diagnostic
  bound. Regressions passed. Corrected Python receipt correlation for
  changed fields and numeric tags. A reference receipt with a live timer
  failed wire validation before separating the scheduler batch. The
  corrected acknowledgement round-trips and the timer survives restart.
- [Approval](../../../relang-docs/topics/reference-operations.md#waiting-up-to-a-day-for-approval),
  [withdrawal](../../../relang-docs/topics/reference-cancellation.md#withdrawing-a-receive-with-two-messages-queued),
  [step](../../../relang-docs/topics/reference-step.md#delivering-a-signal),
  [runner](../../../relang-docs/topics/reference-runner.md#sending-an-approval)
  and [Python](../../../relang-docs/topics/reference-python.md#delivering-a-compiled-signal)
  examples and host restrictions are documented. Managed native ABI 3
  remains script-limited. No new editor tokens or diagnostics.

On macOS arm64, Java 25 toolchain, Gradle 9.9.4, Python 3.13 and Node 24,
ran focused suites above, :pythonTest, :relang-docs:checkExamples and
`./gradlew --no-daemon --continue verifyFast` twice on isolated indexed
inputs excluding unrelated untracked delivery examples. 2,427 core,
861 runner, 19 compiler, 63 LSP, 351 documentation, 67 Python tests
and 275 JVM conformance cases passed. Skill, roadmap, 37 automation and
protected specification checks passed. PR review and verifyAll pending.

## Native qualification

041 UNVERIFIED through 044. Run verifyNative including
:relang-native:nativeInterpreterTest, compiled ApprovalScenario,
:relang-native:runnerTest, shared library and installed Python wheel
for approval replay, FIFO, matching, integer admission and reconciliation.

## 2027-01-01 UTC — PR #118 review

Claude P2 reproduced with a signal in a pending join. Before accepting
a new ID, reserve the deepest pending product on that channel. Replaying a
previous receipt remains valid after creation of a deeper join.
StepSignalTest initially admitted a payload at 47 pairs, now accepts 46
and refuses 47. StepProtocolTest and verifyFast passed again in the
isolated setup (13m31s). The Reference distinguishes nesting depth from
a snapshot byte budget and notes the limitation for later joins.

Claude P3 on 7682cd4 identified an unreachable receive when a previous
message is already buffered. Reproduced the excess depth refusal, then
excluded one pending receive for each earlier buffered message on the
channel. An empty queue still reserves all reachable joins. Independent
language and reference rechecks passed, as did StepSignalTest,
StepProtocolTest, ApprovalProcessTest and verifyFast (13m31s).

## 2027-01-01 UTC — Final standard verification

The two 13m31s fast runs were independent. The depth log started at
00:54:53 UTC and the FIFO log at 01:12:04 UTC. Claude reported CLEAN on
`d2187b9eea896d827b10624f0a80a3cd5c9f9081`. On that candidate,
`./gradlew --no-daemon --continue verifyAll` passed in 4m38s.
The indexed input digest excluding delivery records was
`0a59785119b33f5107f8d54d6371227eb1372c589bd5f4b764708623ad7bf3bc`.
The same isolated setup passed 2,428 core, 861 runner, 19 compiler,
63 LSP, 351 documentation, 41 IntelliJ, 67 Python tests and 275 JVM
conformance cases. Writerside passed 181/181 inspections. Gradle reused
unchanged checks. VSIX installation and host tests passed and the IntelliJ
ZIP built. Kotlin configuration and searchable options tasks skipped.
Empty default TextMate and native tests add no coverage. Dedicated grammar
and host tests passed. Native execution stays deferred as above.
Only development records changed afterward.
