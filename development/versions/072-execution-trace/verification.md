# 072 — Verification

## 2026-12-31 UTC — JVM and independent review

Local macOS arm64, JDK 21 toolchain, Node 24 and Python 3.13. Base
`f0081c6d02c0aa9145bfbbb1deae46472d201be8` with the 072 changes.
No specification differences from the pin. The baseline, 035, 036 and 063
have passing verification records. This managed host extension changes
no grammar, typing, lowering, core I/O, snapshot format or compatibility
rule. Existing step, editor and language tests provide regression coverage.
The raw step caller owns the commit and cannot request this trace.

Both new launcher tests initially failed with unknown option `--trace`.
After implementation, `./gradlew :relang-runner:test` with filters
`--tests '*LauncherProcessTest.trace*' --tests '*ExecutionTraceTest' --tests '*WorkerQuotaTest.laterBreachDoesNotHoldEarlierValidReceipt'`
passed 2 + 9 + 4 cases, zero skipped.

- Timer transitions with the same admitted input produced identical checkpoint
  and journal bytes in JSON and Protobuf with tracing off and on. Both orders
  of two requests returned [21, 22] and the trace matched the committed batch.
- Lost sends and fenced retries used one logical command and distinct attempts.
  Tests covered cancellation, a throwing sink and duplicate delivery. Fresh
  processes stopped after prepare and after publication. Recovery preserved
  the event time and emitted no second logical command.
- Independent review covered the specification, runtime and diagnostics,
  recovery and hosts, documentation and tooling, and test discovery.
  The first implementation omitted journal blockers. The fix projects the
  committed manifest and verified receipts after releasing the lock. The
  quota regression compares the commit and blocked retry with `describe`.
  Producer event IDs and non-UUID execution IDs now use stable hashes.
  The CLI chapter explains an early idle resume. Rechecks found no further issues.
- The [walkthrough](../../../relang-docs/topics/howto-suspend-resume.md)
  ran in two installed JVM launcher processes on
  [order.re](../../../relang-docs/examples/tutorial-execution-control/order.re).
  The timer suspended with exit 75, then resumed after one second with exit
  0 and result 42. Matching IDs linked revisions 1 and 2. Standard error
  included JVM warnings alongside the JSON lines.
- [CLI records](../../../relang-docs/topics/reference-cli.md#tracing-a-saved-execution),
  [attempts](../../../relang-docs/topics/reference-recovery.md#tracing-provider-attempts),
  [suspension](../../../relang-docs/topics/reference-suspension.md#what-the-host-must-do)
  and [compiled programs](../../../relang-docs/topics/reference-native-builds.md#standalone-executable)
  cover the host boundary, redaction and gaps. No new source construct or
  Language Guide chapter. Changed links and navigation checked.

## Pending native qualification

UNVERIFIED for 072 until the reviewed 073 candidate. Run
`./gradlew --continue verifyNative` and check
`NativeInterpreterTest.tracesTheSameAdmittedEventsAsTheJvm` for the
same admitted start and timer at fixed times and
`CompiledProgramTest.tracesTimerAcrossCompiledProcessRestarts` for the
standalone timer, command identity and final result. Test sources compiled
without native execution. Record results in 073.

## 2026-12-31 UTC — Fast verification

Stopped an earlier run when the blocker fix changed its inputs. The checkout
also contains two untracked scripts in examples with no expected-result
comments. Both failed DocumentationTest. Left those files untouched and
verified an isolated copy of all indexed files with read-only access to
the same specification tree.

On `f97e54e0ddba3bc5ac8eba5e24e1f3d7c1562e47`,
`./gradlew --no-daemon --continue verifyFast` passed in 12m 45s.
All 48 tasks executed. The module test reports show 2,384 core, 694
runner, 341 documentation and 63 LSP cases without failures or skips.
The JVM passed 275 conformance cases. The 13 adapter and 57 Python tests,
TextMate and VS Code client checks passed. Full verification, Writerside,
packaged hosts and PR review remain pending at publication.

## 2026-12-31 UTC — Review of 806137b

[PR 110](https://github.com/geomagilles/relang/pull/110) identified a
missing observation on durable resource limits. Four new JSON and
Protobuf cases failed before the fix. On the revised tree, the focused
command above plus `--tests '*WorkerQuotaTest.tracesRetainedLimit*'`
passed 19 cases. The installed launcher reproduced the timer example
with exits 75, 1, 75. It now reports commit, blocked and idle, preserving
the event ID and time across the retry. A retained start uses revision
zero. Both cases omit speculative commands.

Independent rechecks passed. The isolated `verifyFast` rerun passed in
11m 44s, 19 tasks executed and 29 up to date. All 698 runner tests
passed without skips. The other suite counts were unchanged.

## 2026-12-31 UTC — Review of 47307e7

Reproduced missing observations for redelivered timers and queued receipts
in both formats. On promotion to the queue head a receipt also changed
phase from duplicate to idle. The worker now reports the original retained
identity and current blockers without reissuing commands or recording
the retry time. Added `--tests '*WorkerQuotaTest.redeliveringBlockedTimer*'`
to the preceding focused filters. All 21 passed. Independent rechecks
cleared the retry paths and the documentation change limiting verified
claims to the JVM. Restarted fast verification after the promotion fix.
The isolated run passed in 11m 44s with 700 runner tests, no skips and
the same other suite counts. Full and native checks remain pending.

## 2026-12-31 UTC — Full verification

Claude cleared `814bae3fd0c5a87f7378912fbb433c093f2aefa4` on
[PR 110](https://github.com/geomagilles/relang/pull/110). The other
automated review finished without findings. All threads were resolved.

On that isolated revision `./gradlew --no-daemon --continue verifyAll`
passed in 5m 15s. Gradle executed 59 tasks and reused 36. The reports
under each module's build/test-results/test show 2,384 core, 700 runner,
63 LSP, 341 documentation, 19 compiler and 39 IntelliJ cases with no
skips or failures. Core, runner and LSP reused the matching fast results.
The 275 JVM conformance cases, 13 adapter checks, 57 Python tests, TextMate
checks, packaged VSIX installation and extension host passed. IntelliJ
built the plugin ZIP and ran host tests. Optional searchable options
and Kotlin configuration diagnostics were skipped. Native and TextMate
use dedicated tasks instead of their empty default test tasks.

The Docker Writerside build published the checked examples and passed
181 inspections with no warnings or errors in build/writerside/output/report.json.
The local skill, roadmap, specification and GitHub audits passed. Only
development records change after this result. Native execution remains
[deferred to 073](#pending-native-qualification).
