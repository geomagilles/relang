# 044 — Verification

## 2027-01-01 UTC — Replayable random draws

Implementation `971479e4d31742b3bb3585f561824621dd5a7f7a` from `764ec473bc99edd7328734b9cdbef121a7cecbec`.
Followed the [pin](README.md), §§3.2 and 8.2, execution guide §7
and [RFC 027](../../decisions/027-replay-random.md). The initial
RandomStepTest reproduced RL2004, unknown function random.

- Existing call grammar and lowering handle random(): Float.
  FunctionEffectsTest checks typing and transitive purity rejection,
  including omitted defaults. Selection predicate syntax follows in 051.
  LSP, TextMate and packaged editor tests exercise the call.
- RandomStepTest, RandomTransitionTest and RandomProcessTest check
  fixed positions, partially evaluated operands, panic rollback,
  child isolation, malformed counters and one explicit timer per
  resumption. GoldenRecoveryTest passed 92 cases including process
  interruption before terminal publication with both codecs.
  EngineReplayTest, MapEncodingTest, StepProgramTest and
  ReLangResumabilityTest exercise version refusal and recovery.
- [Random numbers](../../../relang-docs/topics/reference-random.md)
  covers bounds, captured decisions and replay with three executable
  examples. See [suspension](../../../relang-docs/topics/reference-suspension.md),
  [steps](../../../relang-docs/topics/reference-step.md) and
  [formats](../../../relang-docs/topics/reference-state-format.md).
- All five independent perspectives cleared. Fixed missing zero counter
  in reference runner admission and added a CheckReference assertion.
  Execution of that check belongs to final native qualification.

On macOS arm64 with Java 25 toolchain, Gradle 9.9.4, Python 3.13 and
Node 24 ran focused core, runner and LSP tests above. Corrected a test
that read raw response bytes without decoding, then reran successfully.
The first fast run found a stale version 18 assertion. Updated
OrderedProductTest to reject versions 18 and 20 and repeated its review.
Ran `./gradlew --no-daemon --continue verifyFast` on isolated indexed
inputs excluding unrelated untracked delivery examples. 2,465 core, 920 runner, 19 compiler, 63 LSP, 363 documentation, 73 Python tests and 275 JVM conformance cases passed.
Skill, roadmap, 37 automation and specification checks passed.
PR review and full verification pending.

## Native qualification

UNVERIFIED pending combined verifyNative for 037 through 044 after
standard checks and review. Include RandomScenario across processes,
ABI 3 interrupted checkpoint, reference runner creation and installed
wheel replay against the same execution ID.

### 2027-01-01 UTC — Combined results for 037–044

Claude cleared `4e5d024b4f6367781e1a7d764fee9d7871c219a9`. The following results
supersede the pending entries above. Only development records changed
after qualification. All commands used the indexed source copy described
above on macOS arm64.

- `./gradlew --no-daemon --continue verifyAll` passed in 4m48s.
  Same fast suite inputs and counts, 43 IntelliJ tests, packaged editor
  and TextMate checks and 181 Writerside inspections with no warnings
  or errors. Optional Kotlin and searchable options tasks skipped.
  TextMate and native default test tasks have no sources. Separate
  verification exercises their hosts.
- `./gradlew --no-daemon --continue verifyNative` passed in 40m30s with
  GraalVM CE 25.6.5.1+2.1, native-image 25.0.5.1. All 275 native
  conformance cases passed, matching the JVM. Passed nativeInterpreterTest
  (30), compiledProgramTest (43), nativeCompilerTest, nativeBytecodeTest
  (23), managedRunnerTest, runnerTest and pythonNativeTest (143).
  JUnit reported zero errors, failures or skips in the three native
  JUnit suites. The reference runner matched both JVM event orders.

| Origin | Evidence on this revision |
| --- | --- |
| 037 | PaymentScenario on interpreter and compiled step, CheckReference.linkedActions, installed wheel payment reopen |
| 040 | TimerScenario on interpreter and standalone, CheckReference.timers and Python timer reopen |
| 038 | EventScenario direct-race across restarts, reference journal replay and Python reconciliation of both attempts |
| 039 | HttpScenario on interpreter and compiled step, CheckReference.httpGet and Python linked HTTP replay |
| 041 | ApprovalScenario on interpreter and compiled step, Python early signal receipt and receiver budget, shared JVM and native signal and timer state |
| 042 | SpawnScenario on interpreter and compiled step, separate child and parent restore and single report in the installed wheel |
| 043 | SpawnScenario with a winning child deadline and delayed report, Python deadline reopen and unsafe child refusal |
| 044 | RandomScenario on interpreter and compiled step, reference admission at zero, interrupted managed C checkpoint at position one, installed wheel managed and raw restarts with one ID |

Managed ABI 3 and the reference provider runner still reject child
creation. Spawn coverage uses raw steps with an external scheduler.
Deterministic fixtures exercise providers. No release or live service
qualification was attempted.

Build outputs relative to the verification root include
`relang-native/build/native/nativeCompile/relang`,
`relang-compiler/build/native/nativeCompile/relangc`,
`relang-native/build/native/stepLibrary/librelang.dylib`,
`relang-runner/build/native/bytecodePoc/runner` and
`relang-python/build/dist/relang-0.1.0.dev0-py3-none-macosx_26_0_arm64.whl`.

## 2027-01-01 UTC — Record corrections after review

Removed obsolete snapshot numbers from SAVE and retained v8 as current.
Marked reference runner coverage partial for CALL, FAIL, STEP, SAVE and
HOST because child creation requires another scheduler. No change to
verified build inputs or native results.
