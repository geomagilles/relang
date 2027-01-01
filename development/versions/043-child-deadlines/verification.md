# 043 — Verification

## 2027-01-01 UTC — Child deadline arbitration

Implementation `a1a93f2af9de9903de98a8bc6229f47a6faf57ac` from `e4689f02c8d0cab50c51ceb2f7b7a1fe52e9b35e`.
Followed the [pin](README.md), §§6.7 and 9.3 and
[RFC 026](../../decisions/026-child-deadlines.md). Previously the
compiled reader rejected a spawn with a timeout. The worker did not
schedule these deadlines. Deployment policy adds no language spelling
or editor syntax. No new grammar, parsing, names, LSP diagnostics or
tokenization are required. The compiler checks effects before binding
and at creation. Reuse 042 for the existing spawn syntax.

- FunctionEffectsTest, SpawnDeadlineTransitionTest and ChildDeadlineStepTest
  verify eligibility through calls and defaults, nested spawn rejection,
  ordinary calls without policy, exact arithmetic up to Long.MAX_VALUE,
  atomic cancellation and the first resolution. Failed, panicked and
  canceled owners stop issuing deadlines. A successful owner can leave
  eligible work running. A local timer race keeps its original semantics.
- ChildDeadlineWorkerTest, DurableWorkerTest and JournalCodecTest passed
  183 runner cases including 20 new worker cases. Both codecs cover
  recovery from invalid policy, migration, pre-creation fences,
  delayed reports, cancellation delivery and a late child panic.
  SpawnProcessTest uses SpawnScenario and a fresh JVM per event,
  starting with a suspending default. The child can complete before
  a deadline but deliver its report too late to win.
- [Guide](../../../relang-docs/topics/reference-spawn.md#when-a-child-has-a-deadline),
  [worker](../../../relang-docs/topics/reference-recovery.md#scheduling-a-child-deadline),
  [step](../../../relang-docs/topics/reference-step.md#delivering-a-child-deadline)
  and [Python](../../../relang-docs/topics/reference-python.md) document
  explicit scheduling and recovery. Three new traces passed checkExamples.
  The provider outbox and managed ABI 3 still reject spawn.
- Independent review covered all five perspectives. Reproduced a compiled
  tick settling a child after parent cancellation. Aligned both backends
  and added paired regression tests. Fixed Python cancellation recovery
  for standalone panics and unchanged states. Documented exclusion ID
  ordering. Rechecks cleared and 73 Python units passed.

On macOS arm64 with Java 25 toolchain, Gradle 9.9.4, Python 3.13 and
Node 24 ran focused Gradle suites above and two passes of
`./gradlew --no-daemon --continue verifyFast` on isolated indexed inputs
excluding unrelated untracked delivery examples. 2,454 core, 917 runner, 19 compiler, 63 LSP, 360 documentation, 73 Python tests and 275 JVM conformance cases passed.
Skill, roadmap, 37 automation and specification checks passed.
PR review and verifyAll pending.

## Native qualification

043 UNVERIFIED through 044. Run verifyNative including nativeInterpreterTest,
compiled SpawnScenario, runnerTest, shared library and installed Python
wheel for independent timer and deadline observations, first-winner
replay, timeout cancellation and a delayed child report.

## 2027-01-01 UTC — PR #120 review

Reproduced TOO_LARGE in StepClosedTest with twelve child timeouts
settling after success at the snapshot limit. Discount only the new
timeout evidence and its cancellation fields in the closed ledger.
Reload and duplicate tick passed alongside ChildDeadlineStepTest.
Expanded RFC 026 with managed and compiled wire changes and refusal
behavior. Repeated verifyFast passed including 275 conformance cases.

## 2027-01-01 UTC — Final standard verification

On e8acdc0643dbf971abdec9a033e43c7087b3c02b, Claude cleared both threads.
verifyFast and verifyAll passed on identical indexed build inputs
using the environment above. 2,455 core, 917 runner, 19 compiler, 63 LSP,
360 documentation and 42 IntelliJ tests passed, with 275 conformance
cases, 181 Writerside inspections and packaged editor checks. Gradle
reused unchanged tasks including IntelliJ tests. Optional Kotlin and
searchable options tasks skipped. TextMate and native default tests have
no sources. Tokenization runs separately. Native qualification follows
in 044. Removal of a published cancellation from a managed journal was
checked by code inspection only. Only development records changed afterward.

## 2027-01-01 UTC — Evidence correction

Corrected the STEP attribution after review. SpawnScenario exercises
a winning deadline across processes. ChildDeadlineStepTest covers
the delayed report and both resolution orders. Build inputs unchanged.
