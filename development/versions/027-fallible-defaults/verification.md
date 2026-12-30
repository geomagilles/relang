# 027 — Verification

See the [plan](plan.md) for the required checks.

## 2026-12-30 · Initial probes

At c15de90 on Linux with JDK 21, ReLangTypeChecker accepted !Int and
let catch = 1. It rejected read() catch 0 with RL1002 and await a or b
over timers with RL2006. Step, runner and continuation tests rejected
the new fallback syntax before the grammar change.

## 2026-12-30 · Focused checks on c15de90 plus local 027 changes

- The initial integrated core run exposed two failures in 2,159 tests.
  Grouped an awaited arithmetic operand and checked the known alternatives
  of opaque fallbacks before deferring the runtime operator check. The
  combined LSP, documentation and selected runner tests passed.
- Reproduced acceptance of a redundant second catch, rejected Boolean
  and unary uses of valid opaque successes, and an invalid assignment to
  a success-only slot. The final isolated type run passed 463 cases.
- A direct bang on an opaque reply would panic on an invalid none. The
  queued echo fixtures therefore group each wait, check a !Int temporary,
  then project its success. The two reply orders give 705. Each failure
  position preserves identity. Both Float and none are rejected before
  retry, which issues the dependent command exactly once.
- Independent review found that erasing the success-only slot type in
  compiled modules allowed a handled failure back into the slot. Reproduced
  on /11. Stopped the first verifyFast run to update the descriptor.
  [RFC 015](../../decisions/015-catch-success.md) is pending acceptance.
  The /12 focused Gradle run passed all 158 tests in StepProgramTest,
  Fallible*, BytecodeBackendTest and ExecutionSemanticsTest with zero skips.
  Loading /11 is refused. The corrected step checks refuse an incompatible
  success slot and preserve none and nested failures across reload.
- Isolated worker tests covered both codecs, a fresh JVM in the fallback
  and retry after admission. The 54 Python unit tests, tokenizer and copy
  checks passed. Native and installed-wheel execution remain deferred.
- The first complete fast run found a stale /11 expectation in
  OrderedProductTest. Updated the current version and refusal matrix
  (/10, /11 and /13). All 13 focused cases passed. Four inferred success
  slot checks covered fresh JVM restoration with JSON and Protobuf.
- Corrected verifyFast passed, including 238 JVM cases, 2,976 JUnit
  tests across core, runner, LSP and docs with zero skips, 54 Python
  tests, 13 adapter checks and tokenizer coverage. Independent language,
  recovery and tooling review corrections are included. Full verification
  and PR review remain open. Native execution awaits the complete series.

### Review and integration with 068

- Integrated main at 12f749c. Kept both sets of editor probes and
  continuation tests. Corrected the LSP document version sequence.
- Addressed all three initial review findings. Accept compatible caught
  replies as bounds and record receivers, distinguish failure-free
  unknowns in diagnostics and require grouping on both range endpoints.
  The runtime location includes the new parentheses.
- Independent follow-up review covered compound operators. Retain the
  known result type alongside the opaque success. Reject incompatible
  timestamp subtraction, keep derived and negated assignments usable
  and check incompatible default types. Corrected the test declaration
  order, field and bound spans and the ordinary request fixture.
- ./gradlew --max-workers=4 --continue verifyFast passed in 31m 03s.
  241 JVM cases and 3,032 JUnit tests (2,219 core, 606 runner, 59 LSP,
  148 docs) passed with zero JUnit skips. Python passed 54 tests and
  the adapter passed 13. All nine focused fallback typing tests passed
  separately. Full verification and final review remain open.

### Second review

- Preserved known numeric alternatives through negation and Bool through
  logical operations. Regression cases now reject mixed arithmetic and
  incompatible Bool and String assignments at compile time. Documented
  grouping for range and slice bounds. Independent re-review found no
  remaining issues in these changes.
- ./gradlew --max-workers=4 --continue :relang-core:test :relang-docs:test
  :relang-lsp:test passed all 2,426 tests without skips in 1m 11s.

## 2026-12-30 · Full verification

PASS on clean c6e91465f14111464492404bcdbc172ec928b805 after independent
review and [Claude review](https://github.com/geomagilles/relang/pull/99)
confirmed all five findings fixed. The reviewed base included 068.
Cloud Linux x86-64, Temurin 21.0.13, Node 24.22.3, npm 11.19.1,
Docker 29.9.2, GRAALVM_HOME unset. RELANG_CORE_OPTS used
`-XX:TieredStopAtLevel=1 -XX:ActiveProcessorCount=2`.

- The Cloud full block ran the structure checks, workflow tests and
  `xvfb-run -a ./gradlew --continue --no-build-cache --rerun-tasks verifyAll`.
  All 94 actionable tasks executed in 25m 37s. Evidence is in
  `/workspace/relang-verification.fMQ9kHuk/full.log` and module
  `build/test-results/test` reports.
- All 3,082 JUnit tests passed without skips. Core ran 2,219 including
  TypeAnnotationTest and module refusal. Runner ran 606 including
  JSON and Protobuf fresh-process recovery, repeated suspension,
  queued replies, one-event delivery and incompatible state refusal.
  Compiler ran 19, LSP 59, docs 148 and the packaged IntelliJ host 31.
- All 241 JVM conformance cases, 54 Python tests, 13 adapter checks,
  both tokenizer tests and installed VSIX host checks passed. The VSIX
  was temporary. The IntelliJ plugin ZIP in `relang-intellij/build/distributions`
  passed its integrity check. Gradle skipped the conditional Kotlin
  configuration check and three searchable-options tasks. The XDG runtime
  directory warning did not prevent host checks from running.
- Examples passed. Writerside passed 181 inspections without warnings
  or errors. Verified archive integrity and rendered range grouping in
  `relang-docs/build/writerside/output/webHelpRL2-all.zip`.
- Main through 3d0aea7 changed only workflow skills and audit scripts
  after this run began. Rechecked both structures and all 24 workflow
  tests. Delivery records and these workflow changes leave suite sources,
  fixtures, build configuration, artifacts, toolchain and environment
  unchanged. No release qualification was requested.

Accepted [RFC 015](../../decisions/015-catch-success.md) under delegated
authority after independent and Claude review, recovery and refusal tests.
Keep matching binaries and unmodified state for rollback. Canonical contract
08 and 10 changes remain separate maintainer work.

### Pending native qualification

UNVERIFIED by request until all eleven PRs for 026–036 have merged.
The pause after 027 leaves the trigger in force. On that exact integrated
revision run `./gradlew --continue verifyNative "-Porg.gradle.java.installations.paths=$TOOLCHAIN_21"`
with the activated GraalVM. Compare interpreter and standalone results with
the JVM for fallible signatures, grouped waits, lazy catch and suspension.
Check /12 refusal of incompatible modules, queued 705 and failure paths,
restart and event traces in the shared library, installed Python wheel
and external runner. Include the [026 cases](../026-runtime-failures/verification.md)
for failure identity, composite causes and absent-option panics.

## 2026-12-30 · Language Guide integration

The first full run includes 19 passing compiler tests confirmed in
`relang-compiler/build/test-results/test`. Corrected the total above.
Main at 15dffb8 replaced the single reference page with chapters.
The new Writerside inputs require another full build before completion.

### Coverage review

Followed Reference → [Language Guide](../../../relang-docs/topics/reference-language-syntax.md)
and checked the chapter order against rl.tree. Mapped reader questions
to the following sections separately from checking the build.

- Which result can fail? [Types](../../../relang-docs/topics/reference-types.md#how-types-combine)
  distinguishes list placement. [Functions](../../../relang-docs/topics/reference-functions.md#parameters-and-results)
  explains declared and inferred results. See fallible.re and result-contract.re.
- When does a backup run? [Failures](../../../relang-docs/topics/reference-failures.md#choosing-a-fallback)
  covers default-count.re, source.re and no-failure.re. The absence
  section checks catch-absence.re. Root outcomes covers silent discard.
  [Names](../../../relang-docs/topics/reference-source.md#identifiers-and-comments)
  covers reserved-catch.re and the ordinary identifier default.
- What does the wait observe? [Awaitables](../../../relang-docs/topics/reference-awaitables.md#grouping-a-wait)
  covers fallback.re and postfix projection. [Operators](../../../relang-docs/topics/reference-operators.md#waiting-and-handling-failure)
  covers await-field.re, ungrouped-wait.re and fallback-chain.re.
  [Loops](../../../relang-docs/topics/reference-loops.md#iterating-over-ranges-and-lists)
  and [slices](../../../relang-docs/topics/reference-lists.md#expressions-in-slice-bounds)
  each check fallback-bound.re.
- What survives restart? [Suspension](../../../relang-docs/topics/reference-suspension.md#waiting-for-a-backup)
  and the [tutorial](../../../relang-docs/topics/tutorial-failures.md#try-a-backup-only-on-failure)
  check backup.re and skip-backup.re with the worker's stock and echo
  providers. [State formats](../../../relang-docs/topics/reference-state-format.md#step-protocol)
  covers the compiled descriptor. No provider is assumed in the file launcher.

The first checkExamples run caught unsupported ordering of two timestamps.
Changed the race example to compare for inequality. The rerun passed.
After independent review, clarified the stock failure and silent discard.
The final focused `:relang-docs:checkExamples` run passed all 275 tests
without skips. Full verification of the new inputs remains open.

## 2026-12-30 · Integrated full verification

PASS on clean 7ee95ffbd0c3f0570a662b6c80f3c6ccd33b6ddf, based on main
15dffb81b3427eb5f2065b72a231b2f2a244ddef. Claude confirmed all seven
findings addressed before this run. Repeated the full Cloud block and
`xvfb-run -a ./gradlew --continue --no-build-cache --rerun-tasks verifyAll`
in the environment above. All 95 actionable tasks executed in 22m 56s.
See `/workspace/relang-verification.gc8ZghZE/full.log` and the six modules'
`build/test-results/test` reports.

- 3,209 JUnit tests passed with no skips, failures or errors across
  core (2,219), runner (606), compiler (19), LSP (59), docs (275)
  and IntelliJ (31). This repeats the recovery, incompatible state
  refusal, typed wait and one-event cases on the integrated revision.
- 241 JVM cases, 54 Python tests, 13 adapter checks, two tokenizer
  tests and the installed VSIX host passed. Verified the IntelliJ ZIP
  and ran its packaged host. The same four conditional Gradle tasks
  were skipped as before. No required check was skipped.
- Guide displays and executable examples passed. Writerside passed
  181 inspections with zero warnings and errors. Checked the resulting
  webHelpRL2-all.zip and rendered chapters for reserved names,
  functions, fallback semantics, precedence and suspended backups.

Only development records changed after this run. Code, fixtures, site
inputs, suite configuration, artifacts, toolchain and environment match.
The [native hold](#pending-native-qualification) remains in force.
