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
