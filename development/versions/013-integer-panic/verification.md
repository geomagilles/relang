# 013 — Verification

## 2026-12-29 · Local development, incomplete

Base `8487602` on macOS arm64, branch `codex/013-integer-panic`, JDK 21 and Gradle wrapper.
Final partial worktree input digest (794 paths outside development and specs)
`8b389b45e8daeee0b251d698ea29202f13563c6086434570e62ce29fb9528666`.
This is a working tree result. No release or merge qualification.

- Before fixes, focused runs exposed nine mixed arithmetic acceptances, incorrect negative duration handling, integer wraparound and unsupported duration operations. The initial skipped-branch test also needed a statement separator. Separate regressions exposed silent stored time narrowing, invalid attempt count handling and the full expression highlighted on division by zero.
- `./gradlew --continue :relang-core:test` after the final diagnostic assertion change ran 1,612 tests, 1,610 passed, none skipped. Two TimeArithmeticTest cases still fail in ModuleFile through StateValueCodec. The interpreter evaluates both zero milliseconds times 2⁶⁴ and one millisecond divided by 2⁶⁴ to zero. The compiled path cannot encode WideInt constants yet. Keep both tests active.
- `./gradlew --continue :relang-runner:test :relang-compiler:test :relang-lsp:test :relang-docs:test conformanceJvm` passed on intermediate digest `6a126f31d3bd9161f7741e22a654fbcb4913fb43bff236d8535cfa6b85826945` after adjusting operator locations, including 398 runner, 18 compiler, 48 LSP and 74 documentation tests and 155 JVM cases. Some tasks reused results.
- After correcting the Float diagnostic advice and adding live edits, `./gradlew --continue :relang-lsp:test :relang-textmate:validateGrammar testVSCodeHost :relang-intellij:test conformanceJvm :relang-core:test` on input digest `ffe61a5298463bd38182ad1aa93a82ab5cea39220bdc4cda5ce81eba1a71f9b4` passed all tasks except core. IntelliJ reused 16 tests. The VS Code host reported unrelated MCP discovery warnings. Core also had one obsolete diagnostic expectation, corrected and rerun above. No JUnit skips in the listed suites.

Pending [RFC 010](../../decisions/010-panic-record.md) approval. No new persisted value, panic or journal formats are active. The 007 profile, storage and recovery work, durable panic, full host and crash coverage, native qualification, complete regression checks, independent final review and PR remain open. The canonical specification is unchanged.

## 2026-12-29 · Integration probes on 8487602 plus local changes

The maintainer conditionally approved [010](../../decisions/010-panic-record.md) subject to crash recovery.
These intermediate results supersede the outstanding WideInt encoding failures above.
The final checks must run on one integrated revision.

- The initial 1,636 core tests passed after the wide constant codec landed. Later focused probes covered snapshot size exhaustion, cancellation, timed settlement, raw wire duplicates, retained input and operator locations. An isolated JUnit rerun of StepRestoreProfileTest, StepWireTest, StepDeadlineTest, StepProgramTest and StepProtocolTest passed 95 tests, including 13 new regressions first observed failing.
- An overlapping native build replaced JVM test classes while subprocesses ran. Discard the mixed runner result. On a consistent isolated classpath, GoldenRecoveryTest and InboxCrashTest passed 60 cases. WorkerQuotaTest and RunnerSessionTest passed 60 cases including process exits after retaining a second receipt and consuming the first. Counts overlap across focused runs.
- The installed Python suite passed 69 tests against the first ABI 2 library. CheckManifest on the same library used separate JVMs for setup, replies, before, after, recover and restored. Both fault injections exited 86. Recovery and the second reopen exited 0. The isolated host additionally covered an invalid policy, withheld expired publication, a lost send, tick ordering and late evidence. The 64-bit magnitude profile suspended 2⁶⁴ − 1 plus one. Increasing the profile to 65 bits recovered the exact value without sending again.
- The reference journal checks covered the two writer fences, quarantine, exact local echo correction, sent and uncertain operations, and replay in a fresh process. The initial native managed C probe reported both queued traces at 705.

Changes during these probes invalidate aggregate qualification. Rerun the integrated suites and record the input digest, skips and review status below.

## 2026-12-29 · Integrated review candidate

Base `8487602`, macOS arm64, JDK 21. The 812 input paths outside development and specs had digest
`5962f06932ea5a6f3061ff3d310a7bfa54e32c444242310cd02349b99b64e564` before and after the fast run.

- `./gradlew --continue verifyFast` passed in 5m13s, 24 tasks executed and 22 up to date. Core 1,675, runner 445, docs 74 and LSP 48 JUnit tests, zero skips or failures. All 155 JVM cases and 39 fast Python tests passed. Skill and roadmap audits plus 28 script checks passed.
- A combined parallel fast and native run exposed a Gradle project lock conflict. Use separate invocations. Corrected stale native diagnostic locations and the archived receipt assertion. A verified receipt clears uncertainty before panic. The standalone managed C check then passed both 705 traces and process exits around publication and panic.
- The reference host passed CheckReference, CheckJournal, CheckManifest and CheckEvents, including forced exits before and after panic commit. CheckVersions initially inspected an intentionally invalid manifest. Verify refusal and compare the stored pointer bytes instead. The duplicate reply probe also exposed a proposed runtime identity returned without a commit. Return the saved identity. The four CheckVersions phases passed after correction.
- Independent follow-up review cleared the numeric error ordering, retained timers and receipts, host identity and tooling findings. The earlier host probes cover focused paths only. Integrated native, full repository, CI and PR review remain pending. No legacy upgrade or release qualification.

## 2026-12-29 · First review fixes

On `f20b437`, `./gradlew --continue --parallel --max-workers=4 :relang-native:runnerTest verifyNative`
passed in 8m29s, 30 tasks executed and 29 up to date. All 50 native JUnit tests, 155 native
cases and 70 installed wheel tests passed without skips. This result predates the fixes below.

- The original installed SDK failed two duplicate completions and the canceled-ID projection. All 29 core SDK tests passed in isolation with the corrected Python module. Reference probes reproduced a stuck inbox after cancellation and a host resource hold surviving migration. CheckJournal retry and CheckManifest setup passed after correction. The added near-capacity framed reply probes still need the rebuilt native host. The old library refused the changed runtime identity as expected.
- Reproduced oversized panic identity, direct and cached numeric budget bypasses, linked source location loss, stale copy and missing historical evidence, revision growth at the snapshot boundary, partial increases and hidden retained receipts. Added regressions and repeated independent review. Documented retained blob growth and assigned reader-safe cleanup to 060.
- A build compiled CheckpointStore before the last copy fix and both new stale-copy tests subsequently failed. On stable input digest `3ab594d7dc006fbcbe361eef7181c786a89b52ab1d781bc201097c178cdfe139` (812 paths), `./gradlew --continue verifyFast` passed in 5m10s with 16 tasks executed and 30 up to date. Core 1,683, runner 453, docs 74 and LSP 48 JUnit tests, zero skips or failures. All 155 JVM cases and 40 fast Python tests passed. The wrapper was stopped after Gradle success to defer native qualification.
- Full standard and native qualification, CI and review of the corrected candidate remain open.

## 2026-12-29 · Independent resource holds

Integrated the four workflow instruction changes from `1607f09`. The specification pin is unchanged.
Four regressions reproduced an unrelated bits increase clearing the host snapshot hold in both codecs.
Keep that hold until the snapshot bound increases. Separately recheck each pending and retained reply.
Two forced process exits after admission reproduced missing diagnostics before the last fix. After
restart a snapshot-only increase now retains the original delivery under a three-bit blocker.
Increasing the bound to six bits admits 32 without another send.

- `./gradlew --continue verifyFast` passed on intermediate input digest `f4064c836911d019c4614e48f957ebfa2a416f866e6ffa6f2b39e34f7228a957` in 5m46s. Core 1,683, runner 457, docs 74 and LSP 48 JUnit tests, zero skips or failures. Some outputs were reused.
- Final input digest `0041300a8be7873b855b5194981b8941cfc473fa594c976b48c5496b96b481b6` after crash recovery changes. `./gradlew --continue :relang-runner:test --tests '*.WorkerQuotaTest' --tests '*.CheckpointJournalTest' --tests '*.InboxCrashTest'` passed all 65 tests with zero skips. Independent follow-up review cleared the crash case. Full checks and native qualification await current review. Native qualification also awaits CI.

## 2026-12-29 · Replay during a manual hold

On `b2cce7d` plus changes, 813 input paths had digest
`7bb04d20fcb74454c884ad63c362e7a887d528bfabde77bb477156747a01616d`.
Twelve cases initially failed. An unlinked host hold now permits independent receipt,
signal and timer reconciliation without guest re-entry. A measured input breach keeps
the queue blocked. Process-halt tests check the original clock in both codecs.
`./gradlew --continue :relang-runner:test --tests '*.HostHoldRecoveryTest' --tests '*.RunnerSessionTest' --tests '*.WorkerQuotaTest' --tests '*.CheckpointJournalTest' --tests '*.InboxCrashTest'`
passed 123 tests, no failures or skips. Independent review found no further regression.
Review, CI, full standard checks and final native qualification remain pending.

## 2026-12-29 · Independent queued diagnostics

On `9b0f8c0` plus changes, 813 input paths had digest
`c0862e5a244cd7c06c3b0018ac2e41e9732b3a501acf08caef0a1042318044c9`.
Six cases failed before the fix. Replay now checks the first delivery's own blocker.
A later oversized receipt keeps its diagnostic and prevents guest progress while the host
settles an earlier valid input. Both codecs cover interruption, timer order, partial
profile increases, duplicate confirmation and cancellation.
`./gradlew --continue :relang-runner:test --tests '*.HostHoldRecoveryTest' --tests '*.RunnerSessionTest' --tests '*.WorkerQuotaTest' --tests '*.CheckpointJournalTest' --tests '*.InboxCrashTest'`
passed 129 tests, no failures or skips. Independent review cleared this fix.
Full standard and native checks await review of this revision. Native also awaits CI.

## 2026-12-29 · Obsolete schedules and independent receipts

On `1e6a5c6` plus changes, 813 input paths had digest
`81e6023794b135b0689856adf17d2e7ce60497e70342be2b0b3ef77a72df1db4`.
Reproduced a lost retained receipt when a signal match became obsolete and rejected
retention behind an interrupted receipt without a manual hold. Retire only stale schedules,
preserve their measured blockers until migration and keep independent receipts in order.
Recovery uses the same decision. No new persisted action.
`./gradlew --continue :relang-runner:test --tests '*.HostHoldRecoveryTest' --tests '*.RunnerSessionTest' --tests '*.WorkerQuotaTest' --tests '*.CheckpointJournalTest' --tests '*.InboxCrashTest'`
passed 139 tests without failures or skips. Independent review cleared both findings.
Full verification awaits review. Native qualification also awaits CI.

## 2026-12-29 · Conflicting evidence

Based on `745595f`. Reproduced conflicting oversized confirmation and invalidation
in both orders, with and without a hold. Cancellation preserves verified receipts
and explicit fenced proofs. An interrupted withdrawal leaves uncertainty intact.
A duplicate invalidation admitted before the intent commit now fences the same
operation until replay. Independent dispatch remains eligible.

- Intermediate digest `d729f5d1d316fcb95f2b2f953eff38fc90c1005e0e462c6207ce1f80acd9aa80`.
  `./gradlew --continue :relang-runner:test --tests '*.HostHoldRecoveryTest' --tests '*.RunnerSessionTest' --tests '*.WorkerQuotaTest' --tests '*.CheckpointJournalTest' --tests '*.InboxCrashTest' --tests '*.WorkerJournalReviewTest'` passed 176 tests with no skips.
- After four failing retry cases, the final 813 inputs had digest
  `0242d7a4f8ab9215f34382b27b136bef1ce18f9e7225bd1c22f871e60e881cb1`.
  `./gradlew --continue :relang-runner:test --tests '*.WorkerJournalReviewTest' --tests '*.WorkerQuotaTest'`
  passed 88 tests without skips. Independent follow-up review cleared the retry race.
  Full standard and native checks await review. Native qualification also awaits CI.

## 2026-12-29 · Final candidate f651d49

Tested `f651d4923841038ae368be6db16437691a9c692b` on macOS arm64 with the Gradle wrapper,
JDK 21 and GraalVM Community 25.6.5.1+2.1. The 813 input paths outside development and specs
had identical SHA-256 digest `0242d7a4f8ab9215f34382b27b136bef1ce18f9e7225bd1c22f871e60e881cb1`
before and after qualification. CI and signed review of the implementation passed on
[PR 71](https://github.com/geomagilles/relang/pull/71). The first evidence commit, `82aeb05`, changes only development records.

- `./gradlew --continue verifyAll` passed in 7m31s. 38 tasks ran and 55 reused outputs.
  2,343 JUnit tests passed with no skips (1,683 core, 504 runner, 18 compiler, 48 LSP,
  74 docs, 16 IntelliJ). All 155 JVM cases and 40 fast Python tests passed.
  TextMate, unpacked and freshly installed VSIX host checks, IntelliJ packaging, examples,
  Writerside webHelpRL2-all.zip and 30 inspections passed. The conditional Kotlin configuration
  and three searchable-options tasks were skipped. Unrelated MCP discovery, XDG runtime
  and Gradle deprecation warnings did not fail the hosts.
- `./gradlew --continue --parallel --max-workers=4 :relang-native:runnerTest verifyNative`
  passed in 8m41s. 24 tasks ran and 35 reused outputs. All 50 native JUnit tests
  passed without skips (22 interpreter, 15 runner bytecode, 13 compiled programs).
  The native compiler and standalone fixtures, all 155 native cases, external JVM host,
  managed C client and 71 installed Python wheel tests passed. Both queued orders
  returned 705 with three unique command keys.
- [007](../../decisions/007-arbitrary-integer-snapshots.md) and
  [010](../../decisions/010-panic-record.md) recovery checks passed. Both worker codecs,
  the compiled reference host and the managed native API cover interrupted commits.
  Reopening a panic preserves its identity and location, fences unsent work and permits
  independent reconciliation. CheckManifest exits before and after panic commit and
  verifies recovery and a second reopen. CheckJournal covers late evidence after quarantine
  and the framed reply boundary. Incompatible code, invalid stored values and a tampered
  runtime pin fail closed. Restore the exact build and matching store together.
- Legacy upgrade testing and release publication do not apply. This qualifies the local
  platform only. Safe reclamation of old manifests and blobs remains assigned to 060.
  Canonical contract edits require a separate specification PR. The specification fingerprint
  remained unchanged. Earlier intermediate failures and pending checks above are superseded.

## 2026-12-29 · Core README clarification

The follow-up review of `82aeb05` identified a stale description of resource diagnostics.
The sole change outside development since `f651d49` is prose in `relang-core/README.md`.
The digest of 813 paths consequently changed to
`b89012615c77de344fa55b23f865617448d42e680627b40b1388dfb6c8783397`.
The README is an input to the documentation example test. `./gradlew --continue :relang-docs:checkExamples`
passed all 74 tests without skips. The runtime, native sources, build configuration,
fixtures, artifacts, platform and toolchain are unchanged, so the native results above still apply.
