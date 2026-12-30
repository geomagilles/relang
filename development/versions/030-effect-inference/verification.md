# 030 — Verification

## 2026-12-30 UTC — Starting point

Started from 9f474e0 after 029 merged. The 2f7998c rules for inline calls,
effect inference and diagnostics still apply. Later target edits remove
sealed records and clarify other language and host contracts without
changing the required checks for this increment.

The nested durability fixture already resumes a helper and returns 20.
On this base the LSP only provides binding hovers, has no inlay hint
handler, and the compiler's bounded direct-call optimization cannot
supply semantic purity or effect traces. Immediate predicates already
allow named suspending helpers. The existing direct-await restriction
remains until 046. Deferred selection predicates and compensation
callbacks remain future language surfaces in 051 and 052.

## Pending native qualification

UNVERIFIED until the combined native checks on the integrated revision
after 036 merges. Include nested caller frames, an omitted default,
fallback, event correlation and fresh-process restoration.

## 2026-12-30 UTC — Focused checks and independent review

- The fixed point propagates effects from bodies and individual default
  expressions. FunctionEffectsTest checks a recursive cycle with 33
  intervening helpers, named arguments, record defaults, fallbacks,
  interpolation and read-only observations. A pure expression can read
  the current snapshot. Clock reads and work creation are impure.
  FunctionEffects.requirePure checks an entire expression including
  arguments, rejects unknown host effects and records related locations
  through imports. No new syntax, source modifier or deferred callback
  is introduced. Ordinary calls still use the existing lowering,
  dispatch, state and recovery contracts. No persisted tag or layout changes.
- The focused StepProgramTest and seven worker tests passed. The [event
  fixture](../../../conformance/events/transitive-calls) returns 42 on
  success. Injecting failure at 4 yields a backup at 14 and later work at
  16, returning 52. StepProgramTest checks six then four caller frames
  and rejects a missing caller. GoldenRecoveryTest covers fresh processes.
  The [timer fixture](../../../conformance/durability/transitive-calls)
  observes a settled timer again and returns 42 after two suspensions.
- All 289 documentation tests passed. The [guide review](plan.md#language-guide-coverage)
  includes five new runnable examples. The installed VSIX and IntelliJ
  tests passed in the focused host run. That run exposed a test spelling
  mismatch between the source shorthand and displayed Awaitable type.
  The corrected LSP suite passed all 62 tests including over-the-wire
  refresh after unsaved import and settings changes.
- Independent review covered all five perspectives. Restricted checks
  now reject stale trees and distinguish host overloads by identity.
  Effect paths use stable source order. Conditional observations account
  for early exits in earlier statements, receivers and arguments.
  Hover rejects positions outside the active file and hints include the
  last call at end of file. Independent rechecks cleared these fixes.
  Focused Gradle reruns of FunctionEffectsTest and the LSP suite passed
  after correcting declaration order and a stray test separator.

## 2026-12-30 UTC — Fast verification

On the integrated changes over 9f474e0, macOS arm64 with Java 25,
`./gradlew --no-daemon --continue verifyFast` passed in 9m 50s.
Core 2,274, runner 622, LSP 62 and documentation 289 passed without
failures or skips. All 256 JVM cases, 13 adapter checks, 54 Python tests,
two tokenizer tests, client lint and compilation passed. Two isolated
grammar copies reflected an intervening source edit. PR review and full
standard verification including Writerside and packaged editors remain
pending. The native hold above still applies.

## 2026-12-30 UTC — PR 102 review

The three regressions failed on 66a29b0 before the fixes. Dynamic
`and` and `or` can construct a handle and cannot prove purity.
An omitted default can return before later defaults or the function
body. A definite snapshot read takes priority over a conditional one.
Hover retains known waits and observations even with unproven purity.
Independent semantic and tooling reviews cleared the corrections.

FunctionEffectsTest and LSP passed in the focused rerun.
`./gradlew --no-daemon --continue verifyFast` passed again in 10m 39s,
including 2,276 core tests, 63 LSP tests and all 256 JVM fixtures.
Full verification awaits a clean review.

## 2026-12-30 UTC — Full standard verification

Claude confirmed all three fixes and reported no outstanding findings on
`96eb10bc9fb558552f16c71fb302672ddc4ebc1a`. With a clean checkout on
macOS arm64, GraalVM 25, JDK 21 for IntelliJ, Node 24, Python 3.13 and
Docker, `./gradlew --no-daemon --continue verifyAll` passed in 4m 8s.
Gradle reused matching results for unchanged inputs.

- Core 2,276, runner 622, compiler 19, LSP 63, documentation 289 and
  IntelliJ 33 passed without JUnit failures or skips. The packaged VSIX
  passed including configuration and dependency updates. IntelliJ
  checks call and declaration scopes and missing delimiter recovery.
  All 256 JVM fixtures, 13 adapter checks, 54 Python tests, two tokenizer
  tests, client lint and compilation passed.
- Writerside passed 181 inspections without errors or warnings.
  Inspected the rendered function and editor chapters in webHelpRL2-all.zip
  for defaults, suspension, snapshot reads, unproven purity and hints.
- Gradle skipped the conditional Kotlin configuration error check and
  three searchable-options tasks. No required standard checks were
  skipped. Native execution remains [pending](#pending-native-qualification).
  The completion update changes only development records.
