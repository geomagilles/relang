# 075 — Verification

## 2026-12-31 UTC — JVM implementation

Reviewed implementation `54fde2505a5d02a4f6fe4c26be7a86dc08c12473` on
`993ac0121b8cd71d542cdb315880bebb5650552a` (main). No specification
drift from `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`. The [acceptance
cases](README.md#acceptance) use the existing managed envelope and
journal. There is no change to stored fields, runtime tags or compatibility
rules. The JSON input is a CLI projection. Scheduled worker APIs keep
their own policies. Raw step hosts continue to supply one request.

### Regression and fixes

- `./gradlew :relang-runner:test --tests '*LauncherProcessTest.explicitEvent*'`
  initially observed exit 0 and result 42 on an event-free preview.
  Both preview and update now fail before opening a writer. Checked
  checkpoint bytes, journal bytes and absence of a new lock.
- `./gradlew --continue :relang-runner:test --tests '*LauncherProcessTest' --tests '*ModuleLauncherTest' --tests '*CliEventTest' --tests '*ExecutionTraceTest'`
  passed 59 initial cases. Independent review covered all five delivery
  perspectives. Reproduced a rejected Start retry after publication,
  disclosure of an invalid signal type and a canceled root printed as
  Java null. Added correlated Start retry, redacted producer IDs and
  signal errors, explicit cancellation output, unique option checks and
  deadlines in inspection for schedulers that missed a trace.
- Reran `./gradlew --continue :relang-runner:test --tests '*LauncherProcessTest.explicitEvent*' --tests '*LauncherProcessTest.inputOnly*'`.
  All 13 passed. Both codecs covered two equal deadlines fired in reverse
  order, early and conflicting deliveries, file-to-inline retry, a
  partially evaluated addition, queued signals, an interrupted admission
  and a provider receipt after an uncertain send with one invocation.
  Deferred named Start and Resume were separate. Updated CLI help,
  recovery and cancellation guidance. Independent rechecks cleared all
  findings. No source-language, grammar, type, lowering, guest diagnostic
  or editor protocol changes. Existing language and editor suites check
  regressions.

### User documentation

The [shipping walkthrough](../../../relang-docs/topics/howto-suspend-resume.md)
ran with the JVM distribution. Start exited 75 at revision 1. Two
inspections showed the pending timer. Explicit TimerFired at 2000 returned
42 and revision 2. Inline redelivery reported duplicate with no commands.
Checked 451 links and anchors, 24 example references and 15 managed shell
blocks. The [CLI](../../../relang-docs/topics/reference-cli.md#managed-events),
[recovery](../../../relang-docs/topics/reference-recovery.md#retrying-a-cli-event)
and [native builds](../../../relang-docs/topics/reference-native-builds.md)
cover host-specific interfaces. See the Language Guide on
[suspension](../../../relang-docs/topics/reference-suspension.md#what-the-host-must-do)
and [timers](../../../relang-docs/topics/reference-operations.md#timers).

### Fast verification

On macOS arm64 with JDK 21, Node 24 and Python 3.13, used an isolated copy
of indexed files to exclude unrelated untracked delivery examples.
The initial `./gradlew --no-daemon --continue verifyFast` passed in
12m 41s before the independent review fixes. On `54fde25` the same
command passed in 13m 28s (25 executed, 23 up-to-date). Reports show
764 runner, 2,384 core, 341 docs and 63 LSP cases without failures or
skips. All 275 JVM conformance cases, 13 adapter checks, 57 Python tests,
TextMate and VS Code client checks passed. Both local audits and 37
Python audit tests passed. At publication Claude review, verifyAll with
Writerside and packaged hosts, and final verifyNative remain pending.

## 2026-12-31 UTC — Provider replies after review of 8b98cfd

Reproduced both findings in LauncherProcessTest. Both initially returned
`Missing or invalid value in --event`. Confirmed now accepts exactly one
of value and reason. A failure binds the saved action name and supplied
timestamp. Valid reply magnitudes are checked by the worker after admission.
The numeric token byte limit remains in force.

After correcting a test that defaulted to Protobuf for a JSON store,
97 tests passed with `./gradlew --continue :relang-runner:test --tests '*CliEventTest' --tests '*WorkerQuotaTest' --tests '*LauncherProcessTest.explicitEvent*'`.
Both codecs cover failure metadata, duplicate delivery and retained input.
CliEventTest covers Completion at and above the bit limit and refusal of
an overlong token. Independent rechecks cleared all five perspectives.
Updated the [CLI reference](../../../relang-docs/topics/reference-cli.md#managed-events).

On the same isolated setup with the revised inputs, `verifyFast` passed
in 12m 19s (18 executed, 30 up-to-date). Reports show 770 runner,
2,384 core, 341 docs, 63 LSP, 275 JVM conformance, 13 adapter and 57
Python cases with no failures or skips. Full and native checks remain pending.
