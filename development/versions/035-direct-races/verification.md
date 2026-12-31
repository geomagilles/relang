# 035 — Verification

## 2026-12-31 UTC — Starting point

On main 0ae42b5 after PR 106, the JVM checker rejected a visible timer
race under wait with RL2008 and accepted operand enumeration. The
first core run after the change exposed four expectations of hidden
sources or automatic cancellation. Updated them for direct selection,
live losers and explicit withdrawal. [RFC 018](../../decisions/018-direct-races.md)
covers worker snapshot 7, step tag 15 and the ordered ledger. Canonical
updates to contracts 08 and 10 remain separate maintainer work.

## Pending native qualification

UNVERIFIED until the combined run on merged 036. Include conformanceNative,
the direct-race executable and three restarts, removed-awaitables compiler
diagnostics, step and worker reply orders, CheckReference.raceRecovery,
C recovery and the installed SDK tests. No native probe ran.

## 2026-12-31 UTC — Focused verification and independent review

- On macOS arm64 with GraalVM 25, the installed JVM launcher passed
  handles/race, durability/direct-race and diagnostics/removed-awaitables.
  EventScenario returned 42 in both orders. The JVM reference adapter
  passed all eight event fixtures, joinRecovery, raceRecovery and
  explicitCancellation. RunnerFixtures generated both composite modules.
- Gradle with --no-daemon --continue passed :relang-core:test (2,371),
  :relang-runner:installDist and 190 selected runner tests across
  DurableWorkerTest, ManagedProtocolTest, LauncherProcessTest and
  GoldenRecoveryTest.replaysEveryQueuedEchoOrder. pythonTest passed 57.
  After adding more cases, 2,373 core and 43 focused runner tests passed,
  including WorkerJournalReviewTest and the nested race in fresh JVMs.
- :relang-docs:checkExamples, :relang-lsp:test, :relang-intellij:test
  and testVSCodeHost passed. Both unpacked and installed VS Code
  extensions ran. The host logged unrelated marketplace lookup failures.
- Independent review found an impossible tie between separate timer
  firings could change a future winner. Reproduced the case, checked
  distinct primitive positions and verified valid shared orders in
  both codecs. Added the shared-order example and host field guidance,
  the native compiler diagnostic case and corrected the historical
  cancellation record. All five perspectives and affected rechecks
  cleared. The archived and current JVM runners each rejected the
  other's checkpoint, preserved its bytes and resumed their own file.
  See [RFC 018 evidence](../../decisions/018-direct-races.md#2026-12-31-jvm-evidence).

## 2026-12-31 UTC — Fast verification

`./gradlew --no-daemon --continue verifyFast` passed in 11m 24s.
All 2,375 core, 669 runner, 63 LSP and 330 documentation tests
passed without JUnit skips. All 270 JVM cases, 13 adapter checks,
57 Python tests, grammar and client checks passed. Both local audits
and 24 audit tests passed. PR review and full standard verification
remain pending at publication.

## 2026-12-31 UTC — Late verdicts after cancellation

On bd061ad the six new WorkerQuotaTest cases reproduced RL3006 after
cancellation committed a retained reply. Confirming another success
or failure, or invalidating the later attempt, could assign its order
to a race won by an earlier child. A restored canceled or panicked
owner now detaches the groups before processing evidence. The canceled
race stays pending and both primitives keep their outcomes. Updated
the guest failure and closure guidance.

`./gradlew --no-daemon --continue` with :relang-core:test,
:relang-runner:installDist, :relang-runner:test filtered to WorkerQuotaTest,
ProtocolBlockerTest, ManagedProtocolTest, WorkerJournalReviewTest and
WorkerLifecycleTest, and :relang-docs:checkGuideExamples passed in
1m 33s. All 2,375 core tests and 150 selected runner tests passed
without skips. The six cases cover cancellation in JSON and protobuf.
Repeated both archived runtime checks. Independent rechecks cleared.

## 2026-12-31 UTC — Full standard verification

Claude cleared both findings on PR 107 and reviewed RFC 018 on
`46d1974ae47160c9a47fca217ffc6afb7baf291b`. Codex reported no findings.
Local `./gradlew --no-daemon --continue verifyAll` passed on the clean
reviewed commit in 12m 54s, reusing matching results for unchanged
inputs on macOS arm64 with GraalVM 25, JDK 21 for IntelliJ, Node 24,
Python 3.13 and Docker.

- Core 2,375, runner 675, compiler 19, LSP 63, documentation 330 and
  IntelliJ 38 passed without JUnit failures or skips. All 270 JVM cases,
  13 adapter checks, 57 Python tests, grammar, client and packaged VS
  Code tests passed.
- Writerside passed 181 inspections without errors or warnings. Verified
  the tie example, nested winner, step race trace, resolution count and
  late evidence in the rendered webHelpRL2-all.zip chapters.
- Gradle skipped the conditional Kotlin configuration error check and
  three searchable-options tasks. All required standard checks passed.
  Native execution remains [pending](#pending-native-qualification).
  The completion update changes only development records.
