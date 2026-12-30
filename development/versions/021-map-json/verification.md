# 021 — Verification

## 2026-12-30 · Baseline and integration

macOS arm64, JDK 21, GraalVM 25 on PATH. The installed JVM CLI on c0ddd49
reported RL1001 at the angle bracket of Map<Int, Int> and the opening brace
of an untyped string-key object. Reviewed [011](../../decisions/011-immutable-map-snapshots.md)
against the 020 tree. Field 18 was free. Worker 4, step 5, compiled format 8
and runner 6 already belonged to 015. Use worker 5, step 6, compiled format 9,
runner 7, ABI 3 and RLS3. Use a matching set of binaries, SDK, compiled programs
and stores for deployment and rollback. No upgrade or historical build comparison.

- The new Python encoding test initially failed because values.Map was missing.
  A second regression exposed false unit and none markers in managed responses.
  After correcting both paths, `./gradlew --continue :relang-core:test --tests '*Map*Test' --tests '*ReLangStateValueTest' --tests '*.NewPrimitiveTypesTest' :relang-docs:checkExamples :relang-lsp:test pythonTest`
  passed in 10s, including 47 SDK tests. The editor fixture initially failed
  TextMate classification of Map. Both Node tests passed after adding it.
- `./gradlew --continue :relang-runner:installDist :relang-core:test --tests '*Map*Test' :relang-lsp:test :relang-intellij:test testVSCodeHost` exposed a changed diagnostic
  for malformed constructor braces and Markdown escaping of the closing angle
  bracket. IntelliJ passed. After restoring RL1001 and decoding the escaped
  hover, both VS Code hosts and the LSP passed in the integrated rerun.
  The core suite still used a checker compiled before the ambiguous map
  type test fix. Recompiling the current sources passed the focused suite.
- `./gradlew --continue :relang-runner:test --tests '*.MapCrashTest' :relang-core:test --tests '*Map*Test' --tests '*ReLangStateValueTest' :relang-lsp:test :relang-runner:installDist testVSCodeHost` exercised MapCrashTest.
  The first crash harness assumed that committing a successful receipt
  acknowledged it. The corrected test observes the unacknowledged receipt,
  acknowledges it and verifies replay without another send. All 20 process
  terminations passed across strict and optional keys, put keys and values
  and a literal entry. Each case compares a normal run with termination before
  and after checkpoint write for both JSON and protobuf.
- `./gradlew --continue :relang-runner:test --tests '*.RunnerSessionTest.rejectsInvalidNestedMapReplies*' --tests '*.GoldenRecoveryTest.restoresMap*' --tests '*.DurableContinuationTest.restoresMap*' :relang-core:test --tests '*.MapExecutionTest' --tests '*.StepWireTest' --tests '*.MapObjectTypeTest' --tests '*.MapEncodingTest' :relang-runner:installDist` passed in 17s, covering
  fresh processes, map replies, invalid nested records and RLS3 frame checks.
  The JVM CLI passed eight new shared cases, including exact JSON output and
  five suspensions. Review identified a leading BOM in embedded JSON and
  a 260-level object that could fail only after restore. Both failed before
  the fix and passed afterwards. The checker now reports wrong method arity
  at the method name. Independent rechecks cleared the corrections.
- Native execution and installed-wheel checks remain scheduled in [025](../025-transfer-boundary/plan.md).
  The full native suite must qualify the ABI and format changes before release.
  No automated hosted CI was requested. Structural equality follows in 022.

## 2026-12-30 — Pre-review checks on macOS arm64

- Base c0ddd49, 999 inputs outside development and specs, SHA-256
  `6515fb84cdb4618a1eb0a0dbc2804c47e8bde7a042c72cc0659604e79e6f9446`.
- `./gradlew --continue verifyFast` passed in 8m14s. Three Markdown examples
  changed names during the run. The repeat passed in 1m48s with identical
  input digests before and after, 10 executed tasks and 36 up to date.
  All 216 JVM cases, 13 adapter checks and 47 Python tests passed.
  Full local verification follows review. Native qualification remains in 025.

## 2026-12-30 — PR #84 review of d7d7d00

- Reproduced lost map context through list and product alternatives and
  chained append. Propagate the applicable alternative types. Preserve
  ambiguity errors and reject interpolation. Under §4.3 and the collections
  proposal §9.1, uniqueness applies to decoded map keys. A JVM CLI probe
  retained both names in `{"a":1,"a":2}`. A second returned 2 after appending
  a map to a contextually typed list. All 342 isolated frontend tests passed.
- The journal regression initially accepted an unknown map field. Check
  the map, entry, key and value recursively. Invalid JSON insertion now
  reports RL3001 with the expression range and no payload, replacing an
  unlocated Java exception reproduced in two tests.
- `./gradlew --continue :relang-runner:test --tests '*.JournalCodecTest' :relang-core:test --tests '*.MapExecutionTest' --tests '*.MapObjectTypeTest' --tests '*.RuntimeDiagnosticsTest' :relang-runner:installDist`
  passed in 2s, 21 core and six runner tests without skips. The 999-input
  digest is `83f3ba62e25fb6b86b4ccd07da8fa506bff3477a91550f29eb6528167f587766`.

Independent recheck reproduced two more gaps. Direct and optional append
on a union of lists now check the argument against every element type.
The journal rejects unspecified and unknown map key kinds at admission.
The same focused command passed again in 2s with 22 core and six runner
tests, no skips. All 343 isolated frontend tests passed. Final review input
digest (999 files) `cd6417701e9655e8c7d5c9673097cb6ba3925c05facba873f31c9f5a41c7ccf4`.

## 2026-12-30 — PR #84 documentation follow-up on fcd3e66

The language reference now distinguishes map key uniqueness from repeated
JSON names. `./gradlew --continue :relang-docs:test` passed in 8s with
124 executable cases and four surface tests, no skips. The new example
asserts both occurrences in source order. The 999-file digest is
`8f3e6af3f16ab789a77d44c624d6e89a484ca6f209c54d735289c2f298603deb`.

## 2026-12-30 · Full verification

Reviewed revision `d4e827a548930b456c6ee091a593b77bae04506e`, macOS arm64,
JDK 21, GraalVM 25 on PATH. The preceding 999-input digest matched before and
after verification. Both hosted reviews cleared the implementation. All six
threads were resolved. The closing commit changes development records only.

- `./gradlew --continue verifyAll` passed in 8m56s. Gradle executed 37 tasks
  and reused 56. Both unpacked and installed VS Code hosts exited 0.
  IntelliJ packaging, TextMate, examples and Writerside passed despite the
  XDG_RUNTIME_DIR warning. Gradle skipped the conditional Kotlin configuration
  check and searchable-options tasks.
- The six build/test-results/test suites reported 2,014 core, 543 runner,
  18 compiler, 58 LSP, 25 IntelliJ and 128 documentation tests. No JUnit
  failures or skips. All 216 JVM conformance cases, 13 adapter checks, 47 Python
  unit tests, both structure audits and 22 audit and workflow tests passed.
- Native qualification remains scheduled for 025 by maintainer request.
  No native run, release, migration or automatic hosted CI was attempted.
  Structural equality follows in 022.
