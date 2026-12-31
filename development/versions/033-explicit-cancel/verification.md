# 033 — Verification

## 2026-12-31 UTC — Starting point

Started at a5d48de after 031 and 032 merged. Compared pin 2f7998c
with the current specification. Later blocker and profile changes
do not change the cancellation rules. The 032 JVM rejected both
`h.cancel()` and `[h].cancel()` with RL2010.

[RFC 016](../../decisions/016-explicit-cancellation.md) records the effective
reason and the host evidence required to withdraw a command. Both
worker snapshot 6 and compiled module 13 require a matching build.
Older stores must stay paired with the old binaries. Contracts 08 and
10 require separate maintainer updates. No grammar change is needed
for an ordinary member call. Cancellation returns Unit, can change
execution state and does not suspend. Parent and compensation producers
are outside this increment. Automatic sibling cancellation for managed
requests and receives remains transitional through 034 and 035.

## Pending native qualification

UNVERIFIED until the combined run on merged 036. Include the shared
timer and diagnostic cases, compiled recovery, native compiler rejection,
CheckReference with the real library, C worker crash at admission and
installed Python runner withdrawal across reopen. No native probe ran.

## 2026-12-31 UTC — Focused verification and independent review

- On macOS arm64 with GraalVM 25.0.1, ran
  `./gradlew --no-daemon --continue :relang-runner:installDist :relang-core:test --tests "*.ExplicitCancellationTest"`.
  Both tests passed. The full core run identified three stale version
  expectations in ReLangResumabilityTest, MapEncodingTest and
  OrderedProductTest. Updated them and reran all 2,330 core tests.
  DurableWorkerTest and the two new GoldenRecoveryTest scenarios
  passed 133 checks including JSON and protobuf restart after closure,
  after sending surviving work and before consuming a queued success.
- The installed JVM passed conformance/check.py cases
  durability/explicit-cancel with one restart and diagnostics/invalid-cancel
  with RL2010 on all 15 characters. An isolated Java 25 adapter delegated
  loading, validation and stepping to the JVM StepProgram. CheckReference
  passed explicitCancellation, lateBeforeAck, lifecycle and boundaries.
  This exercises the Java journal and CLI without qualifying the library.
- All 316 documentation tests, 63 LSP cases and 36 IntelliJ cases passed.
  VS Code passed in development and with the installed VSIX. Copied and
  compared the grammar twice in isolation with a temporary source edit.
  The [guide](plan.md#language-guide-coverage) includes eight checked
  examples under cancellation, including invalid, optional and late-reply.
- Independent reviews covered all five perspectives and the RFC. JVM
  probes reproduced an accepted conflicting reason and a rejected
  withdrawal when retiring the last provisional attempt woke guest code.
  Require the retained reason for authoritative state and accept a
  reawakened withdrawal only with the exact cancellation result. Only the
  worker checkpoint mirror omits the host fences. EngineReplayTest and
  ManagedTransitionTest passed the corrected cases in focused probes.
- StepDeadlineTest.materializesVerifiedHostCancellationAfterSuccess
  reproduced rejection of a verified no-effect outcome during terminal
  projection. Preserve that proof while rejecting unsolicited ordinary
  completions. All 128 StepProgramTest, StepDeadlineTest and
  StepProtocolTest cases passed together. Clarified same-step command
  visibility, signal hosts and withdrawal exclusions. Added the held
  compiler diagnostic case. Independent rechecks cleared all findings
  and verified navigation and example paths across 15 changed topics.

## 2026-12-31 UTC — Fast verification

`./gradlew --no-daemon --continue verifyFast` passed in 10m 30s.
Core 2,332, runner 641, LSP 63 and documentation 316 passed with no
JUnit skips. All 267 JVM fixtures, 13 adapter checks, 55 Python tests,
grammar validation and the client checks passed. Both local audits and
24 audit tests passed. Full standard verification and PR review remain
pending at publication. Native execution remains on hold.

## 2026-12-31 UTC — PR 105 review

Reproduced both behavior findings on 84a4f08. An explicit withdrawal
after a failed join reported sibling instead of requested in JSON and
protobuf. An untyped empty list reported RL2010 instead of the RL2001
element type diagnostic. DurableWorkerTest and ExplicitCancellationTest
passed the new focused cases after correction. The guide now explains
the provisional sibling mark and the handle element annotation.
Corrected the stale SAVE inventory version.

Independent review found a restart between the two cancellations could
invalidate the immutable ledger. Reproduced the failure in History.append.
Preserve the sibling entry and append the explicit request. All four
combinations of codec and prior command history passed restart and import
using the JVM test harness. The CheckReference JVM adapter also passed
SENT and SENDING cases without a queued reply, including restart and
late success. Independent rechecks cleared the fixes. Stopped the obsolete
fast run that had compiled the old ledger and restarted it on the fix.

`./gradlew --no-daemon --continue verifyFast` passed again in 10m 34s
with 2,333 core, 647 runner and all 267 JVM conformance cases.

## 2026-12-31 UTC — Full standard verification

Claude confirmed all four fixes on
`395e703510a7cc6df3e5e9bb8288d786db52a552` and reviewed RFC 016.
Codex reported no findings. Claude's test environment hit HTTP 429
downloading a plugin. Local verification on the clean reviewed commit
passed on macOS arm64 with GraalVM 25, JDK 21 for IntelliJ, Node 24,
Python 3.13 and Docker. `./gradlew --no-daemon --continue verifyAll`
passed in 4m 19s, reusing matching results for unchanged inputs.

- Core 2,333, runner 647, LSP 63, compiler 19, IntelliJ 36 and documentation
  316 passed without JUnit failures or skips. All 267 JVM fixtures, 13
  adapter checks, 55 Python tests, grammar, client and packaged VS Code
  tests passed.
- Writerside passed 181 inspections without errors or warnings. Verified
  cancellation, signal release, step withdrawal IDs and stored reasons
  in the rendered webHelpRL2-all.zip chapters.
- Gradle skipped the conditional Kotlin configuration error check and
  three searchable-options tasks. All required standard checks passed.
  Native execution remains [pending](#pending-native-qualification).
  The completion update changes only development records.
