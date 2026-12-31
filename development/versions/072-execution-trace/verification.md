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
