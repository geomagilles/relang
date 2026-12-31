# 073 — Verification

## 2026-12-31 UTC — JVM and independent review

Local macOS arm64, JDK 21 toolchain, Node 24, Python 3.13. Based on
`9305358fd2d9d8a4c96ffc670fbefbf037619864` after the confirmed merge of
[072](../072-execution-trace/verification.md). No specification drift.
No new persisted fields, runtime tags, compatibility rules, source syntax,
guest evaluation or language diagnostics. The managed journal owns the
commit pointer. Step programs and standalone entry points have no
inspection command. Existing step, language and editor checks apply
as regressions.

The new launcher tests initially rejected the unknown option. Corrected
the process helper to keep the checkpoint next to its option. The command
`./gradlew :relang-runner:test --tests '*LauncherProcessTest.inspectState*' --tests '*LauncherProcessTest.helpDescribes*' --tests '*StateInspectionTest' --tests '*ReadOnlyStoreTest'`
passed 3 launcher, 8 process and path, and 12 storage cases without skips.

- Both codecs covered Running, Suspended, Completed, Failed, Canceled
  and Panicked. A fresh process inspected a named start without issuing
  its request. Two inspections of uncertain delivery with Wait and
  InvalidPolicy preserved file contents and one provider call. The IDs
  matched 072. A top-level OrFailed showed only category and ID. A list
  with the same failure stayed Completed. Payload, message and cause
  sentinels were absent from both streams.
- Read-only copies with and without a lock, interrupted prepares, committed
  pointers before mirror replacement, foreign builds, damaged journals,
  local contention and a writer in a separate process were exercised.
  A write hook failed the test on unexpected storage writes. Inspection
  reads the saved profile and leaves the worker's repair path untouched.
- Independent review covered all five delivery perspectives. Fixed
  ambiguous normalization through symbolic links, rejected dot leaves,
  separated JVM-wide contention from writer conflicts and clarified CLI
  help and visible IDs. The public build identifier is the verified runtime
  identity. The private checkpoint fingerprint can depend on arguments.
  Two named launches with different arguments report the same build.
  Rechecks cleared the findings.
- Verified links and the [timer walkthrough](../../../relang-docs/topics/howto-suspend-resume.md#check-the-saved-timer).
  Two JVM inspections after the timer was due showed the same operation
  and revision 1. Explicit resume returned 42. Inspection then reported
  Completed at revision 2 with the timer in history. See the [CLI](../../../relang-docs/topics/reference-cli.md#inspecting-a-checkpoint),
  [journal](../../../relang-docs/topics/reference-state-format.md#managed-worker-journal)
  and [root outcomes](../../../relang-docs/topics/reference-failures.md#root-outcomes).
  No new Language Guide construct.

## Native scope

UNVERIFIED at publication. After review and standard verification, run
`./gradlew --continue verifyNative` for both
[072 cases](../072-execution-trace/verification.md#pending-native-qualification)
and `NativeInterpreterTest.inspectsDueTimerWithoutFiringIt` in 073.

## 2026-12-31 UTC — Fast verification

On `be10973b85b8b27ba7d8dbbbd3e6175b0456bce7` the isolated indexed
sources passed `./gradlew --no-daemon --continue verifyFast` in 11m 50s.
The same untracked examples as in 072 remain outside the PR. Gradle
executed 19 tasks and reused 29. Test reports show 722 runner, 2,384
core, 341 documentation and 63 LSP cases without skips or failures.
All 275 JVM conformance cases, 13 adapter checks, 57 Python tests,
TextMate and VS Code client checks passed. Full verification including
Writerside and packaged hosts, review and native qualification remain
pending at publication.

## 2026-12-31 UTC — Review of 08c3c7f

[PR 111](https://github.com/geomagilles/relang/pull/111) review found
three problems. Distinguish missing files from denied reads, classify
unsupported versions as incompatible and recheck writer exclusion when
reading an initially lock-free copy, including on validation failure.
Five regression cases failed before the fixes. Independent rechecks
also caught malformed mirrors and inaccessible parent directories.
Four more cases reproduced those errors. All findings cleared locally.
The snapshot exception carries a version error in memory only.

The initial focused command plus `--tests '*CheckpointJournalTest.unsupportedOrUnrelated*'`
passed 34 checks with no skips. Repeated the shipping walkthrough
through resume and completion. The indexed fixes passed
`./gradlew --no-daemon --continue verifyFast` in 12m (25 executed,
23 up-to-date). All 731 runner tests passed. Other counts match
the first fast run. Local audits passed.

## 2026-12-31 UTC — Review of 19c6ebb

Four new cases reproduced misleading directory errors for denied
ancestors and regular files in both formats. Read parent attributes
before comparing paths. Added an unsupported manifest version to
the checksum-valid regression using a new blob and journal pointer.
Independent runtime and host reviews cleared both changes. All 38
focused checks passed, including denied access on this host. The
indexed fixes passed `./gradlew --no-daemon --continue verifyFast`
in 11m 57s (18 executed, 30 up-to-date), including all 275 JVM cases.

## 2026-12-31 UTC — Review of 83f7e17

A valid directory reached through a symbolic link followed by `..`
can disappear from the normalized path. Both codecs reproduced an
incorrect read error. The inspector now rejects the path as ambiguous
when normalization cannot be shown to preserve the directory. Both
independent rechecks and 38 focused checks passed. The indexed fixes
passed `./gradlew --no-daemon --continue verifyFast` in 11m 54s
(18 executed, 30 up-to-date), including 275 JVM conformance cases.

## 2026-12-31 UTC — Reviewed implementation

Claude confirmed all six findings fixed on
`660b8a0c80a636e5a7126912c5d6d69761f829c9`. Codex had no findings.
The isolated indexed sources passed `./gradlew --no-daemon --continue verifyAll`
in 4m 40s (33 executed, 62 up-to-date). All 735 runner, 2,384 core,
19 compiler, 341 docs, 63 LSP and 39 IntelliJ cases passed with no
skips, including reused IntelliJ test and plugin ZIP outputs. The
unpacked and installed VSIX host runs exited 0 despite client shutdown
messages. Writerside passed 181 checks with no warnings or errors.
All 275 JVM conformance, 13 adapter and 57 Python tests passed.
Gradle skipped optional Kotlin configuration and searchable options.
Empty default native and TextMate test tasks have dedicated checks.
TextMate and VS Code client checks passed.

## Combined native qualification

2026-12-31 UTC on the same reviewed revision
`660b8a0c80a636e5a7126912c5d6d69761f829c9`, macOS arm64, GraalVM CE
25.6.5.1+2.1, Native Image 25.0.5.1. After standard verification,
`./gradlew --no-daemon --continue verifyNative` passed in 36m 41s
(28 executed, 31 up-to-date). No native test skips.

- [072](../072-execution-trace/verification.md#pending-native-qualification)
  passed `NativeInterpreterTest.tracesTheSameAdmittedEventsAsTheJvm`
  for identical admitted start and timer inputs and
  `CompiledProgramTest.tracesTimerAcrossCompiledProcessRestarts`.
- 073 passed `NativeInterpreterTest.inspectsDueTimerWithoutFiringIt`
  for JSON and Protobuf. The suspended revision, execution ID and
  operation matched the trace. The checkpoint and journal stayed unchanged.
- Inspected XML for all 24 interpreter, 36 standalone and 23 native
  bytecode cases. All 275 native conformance cases and 117 Python
  tests passed with the installed arm64 wheel. Checked the interpreter,
  compiler, production librelang and wheel outputs. The native compiler,
  external C clients, managed runner recovery and ABI checks passed.
  The reference runner matched JVM steps in both event orders across restart.
  See [native builds](../../../relang-docs/topics/reference-native-builds.md).

## 2026-12-31 UTC — Final documentation and verification

Claude flagged stale native status in the inventory after qualification.
Updated the dashboard, changelog, language inventory and both compliance
tables. Independent review, Claude and Codex cleared the changes on
`aa23c568d9ed42a9e86fbedc035bcf785e454385`. No open findings.

The revised reference pages required a fresh
`./gradlew --no-daemon --continue verifyAll` on that revision.
It passed in 6m (19 executed, 76 up-to-date). All 341 documentation
tests and 181 Writerside checks passed, with no warnings or errors in
the Writerside report. Both VS Code host runs exited 0. Other test
counts and optional task exclusions match the reviewed implementation.
The diff since `660b8a0` contains only development records, two Writerside
pages and the runner README. Native sources, tests, fixtures, build
configuration, toolchain and environment were unchanged. SHA-256 values
for the interpreter, compiler, production library and wheel still matched.
The final status update changes only development records. Local structure,
history and specification protection checks passed.
