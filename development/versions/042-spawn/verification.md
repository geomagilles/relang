# 042 — Verification

## 2027-01-01 UTC — Isolated named children

Implementation `4a8a835aff1b9308c993b1e18ddb66f4de5b027d` from `056f02fcf82ac1e7dae8574abef70c61b464a205`
after 041. Used the [042 pin](README.md), [RFC 025](../../decisions/025-spawn.md)
and current 067 positional groups. Main retains the named-function and
constructor rules. The previous grammar could not express a spawned call.

- SpawnTypingTest, FunctionEffectsTest and ModuleLinkerTest check named
  targets, transfer, warnings and parent effects. Lowering uses a separate
  parent frame for defaults. An omitted default with an early return is
  rejected before evaluation. Explicit values bypass that default.
- SpawnScenario runs fresh JVM processes for each timer, creation and
  report. The first example compared String? directly with String. Using
  the same declared type on both sides preserves the intended ID check.
  SpawnStepTest and SpawnTransitionTest exercise wrong identities,
  malformed inputs and both continuations. A fabricated panic ID was
  rejected. The corrected test uses the child's actual ID. Reproduced
  rejection of a forwarded failure and preserved its original metadata.
- SpawnWorkerTest covers both worker codecs, crash points on creation
  and reporting, one child across placement retries and migration,
  100-bit input under 128 bits after the default drops to 64 and
  64-bit admission after parent migration to 128. Check delayed and
  oversized reports, cancellation on either side of admission and
  surviving intent after successful closure. Direct and propagated
  cancellation failures are wrapped. Nested failures remain data.
- Focused Gradle checks included 196 core, 143 runner and three LSP tests,
  including DurableContinuationTest, ManagedProtocolTest, RunnerSessionTest,
  JournalCodecTest and ReLangLspSessionTest. All passed. Ran
  `sh relang-python/check.sh unit` and `:relang-docs:checkExamples`.
- All five independent review perspectives cleared. Reproduced an action
  name collision with a private http.get and rejection of a previously
  reserved verdict after parent cancellation. SpawnStepTest and
  StepReconciliationTest pass after both fixes. The SDK now exposes
  pending spawns on restart and explicit child cancellation. Documented
  the framed child cancellation exception.
- [Child executions](../../../relang-docs/topics/reference-spawn.md)
  includes six checked examples. See [worker](../../../relang-docs/topics/reference-recovery.md#managing-a-child),
  [step](../../../relang-docs/topics/reference-step.md#starting-a-child)
  and [Python](../../../relang-docs/topics/reference-python.md).
  The managed C ABI and reference provider outbox lack child scheduling
  and reject spawn. Raw hosts must supply the locking and child store.
  Keep canonical contract changes separate.

On macOS arm64 with Java 25 toolchain, Gradle 9.9.4, Python 3.13 and
Node 24 ran `./gradlew --no-daemon --continue verifyFast` on isolated
indexed inputs excluding unrelated untracked delivery examples.
The initial run caught a stale format assertion. OrderedProductTest
now requires version 17 and checks rejection of 16 and 18.
2,442 core, 889 runner, 19 compiler, 63 LSP, 357 documentation, 70 Python tests and 275 JVM conformance cases passed. Skill, roadmap, 37 automation and protected
specification checks passed. PR review and verifyAll pending.

## Native qualification

042 UNVERIFIED through 044. Run verifyNative including nativeInterpreterTest,
compiled SpawnScenario, runnerTest, shared library and installed Python
wheel for independent child checkpoints, deferred defaults, timer events,
report delivery and recovery. No managed C child creation is supported.

## 2027-01-01 UTC — PR #119 review

Claude identified three issues. Reproduced a blocked race in both codecs
and a missing parent ID on a child failure. On closure preserve retained
reports with their original timestamps after recording the winner.
Verify the parent of new failures in both runtimes and preserve forwarded
metadata. Document every sibling store file and the risk of incomplete
restoration. All affected independent review perspectives cleared.

SpawnWorkerTest passed all 32 cases, including panic after a provider
receipt. The provider failure test initially returned a failure from
an Int function. Its corrected contract includes Failure. SpawnTransitionTest
covers nested reports and rejects forged origins. Step, replay, quota,
session, failure and worker checks passed, as did 71 Python units.
Refreshed verifyFast on the corrected inputs passed including 275 JVM
conformance cases. Full and deferred native verification remain pending.

## 2027-01-01 UTC — Follow-up on PR #119

Reproduced Inconsistent managed inbox with a queued firing behind
two retained child reports. Closing a parent now checks the remaining
schedules and records obsolete firings as superseded. Both codecs
passed SpawnWorkerTest and WorkerQuotaTest. Updated the JVM, protobuf
and Python helper instructions. Independent recovery and documentation
rechecks cleared. Refreshed verifyFast passed. The final prose clarifying
that withParent returns a new value will run through Writerside in verifyAll.

## 2027-01-01 UTC — Final standard verification

Claude cleared `1e9b18a7b334013597647b2d524852c69898c26e`.
On that candidate `./gradlew --no-daemon --continue verifyAll`
passed in 5m20s using isolated tracked inputs. Passed 2,443 core,
897 runner, 19 compiler, 63 LSP, 357 documentation and 42 IntelliJ
tests with no skips or failures, 275 JVM conformance cases, TextMate,
packaged editor checks and 181 of 181 Writerside inspections.
Gradle skipped optional Kotlin configuration and searchable options.
Empty default native and TextMate test tasks do not qualify native
behavior. Native checks remain deferred through 044 as requested.
Only development records changed after this run.
