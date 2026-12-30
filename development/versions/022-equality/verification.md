# 022 — Verification

## 2026-12-30 · Baseline

On 626726f the installed JVM CLI returned true for both `42 == 42.0`
and a pair of `Int | Float` variables holding 42 and 42.0. It rejected
`true == 1 < 2`, `json("1") == json("1.0")`, equality on two maps and
`[x] == [x]` with NaN x. The target remains 3195b86 with no specification drift.

## 2026-12-30 · Integration on macOS arm64

- Base 626726f, JDK 21, GraalVM 25 on PATH. The CLI reproduced the
  failures in types/equality, durability/equality and diagnostics/comparison-mixed.
  Adapted types/ordered-pairs to name the shared union before the statements.
  The two groupings remain unequal and the match still selects the nested arm.
- `./gradlew --continue :relang-core:test --tests '*.FloatPrimitiveTest' --tests '*.StructuralEqualityTest' --tests '*.EqualityTypeTest' --tests '*.ExecutionSemanticsTest' :relang-runner:installDist :relang-docs:test :relang-lsp:test :relang-intellij:test testVSCodeHost`
  passed the editor hosts including both VS Code modes and 26 IntelliJ tests.
  Four core cases failed. Two lacked parentheses around products, one compared
  differently grouped products directly and one still expected a dynamic
  comparison to reach runtime. Use typed bindings for unknown replies. Cover
  rejection at compile time. Typed wrappers also preserve the original order
  and short-circuit assertions in three runner cases.
- `./gradlew --continue :relang-core:test --tests '*.FloatPrimitiveTest' --tests '*.StructuralEqualityTest' --tests '*.EqualityTypeTest' --tests '*.ExecutionSemanticsTest' :relang-runner:installDist :relang-docs:test :relang-lsp:test :relang-runner:test --tests '*.GoldenRecoveryTest.restoresStructural*' --tests '*.DurableContinuationTest'`
  passed in 38s. XML reported 94 core, 22 runner, 133 documentation and 59
  LSP tests without failures or skips. Nine selected JVM cases passed, including
  imported aliases, ordered products, comparison diagnostics and recovery.
- Runtime representations distinguish numeric variants and map key kinds.
  As in 018, an empty list has no element tag. Equality reports RL2006 for
  unions with indistinguishable alternatives. Repeated JSON names retain
  occurrence order per name while distinct keys are unordered. Direct handle
  identity remains in 031. No snapshot schema, compiled tag or ABI change.
  Native qualification remains scheduled for 025.

## 2026-12-30 · Fast gate and independent review

- `./gradlew --continue verifyFast` passed in 7m25s, 13 tasks executed,
  33 up to date. All 222 JVM cases, 13 adapter checks and 47 Python tests
  passed. Unchanged digest over 1,017 inputs outside development and specs
  `889d4f350c1e3c188389bb419de21598a85858458089b488786d27d415ca80f9`.
- Review identified two missing CheckReference registrations for 025 and
  an inaccurate insertion diagnostic when comparing malformed JSON. The CLI
  also treated a leading BOM as valid. Both probes now emit RL3001 on the
  comparison. `./gradlew --continue :relang-core:test --tests '*.StructuralEqualityTest' --tests '*.MapExecutionTest' :relang-runner:installDist`
  passed in 3s, 19 tests without skips, on 1,017 inputs with digest
  `c0cb23b9401c10a8fd6b4e3b50632bcf1f90207a771b88ff3e6cef3b86640312`.
  Full verification follows hosted review.

## 2026-12-30 · PR #85 review of 13f8188

Reproduced RL2006 on a plain Failure message, an unwrap failure operation
and metadata, and a union of a sealed parent with its variant. All three
JVM CLI programs now return true. A variant keeps its nominal tag. An
overlap in a product still requires checking both columns for erased data.
Failure inspection supports known paths and aliases before reassignment.
Arbitrary host replies still need checked bindings. Full Failure modeling
follows in 026.

Independent review found strict access through optional metadata reaching
runtime, optional members compared with nonoptional values and a lost
metadata type before reassignment. Added regressions for all three.
The CLI now gives RL2010 for a strict step after optional meta or cause
and returns true with safe steps and an absent receiver.

`./gradlew --continue :relang-core:test :relang-docs:test :relang-lsp:test :relang-runner:installDist`
passed in 15s on the integrated corrections. All 2,038 core, 59 LSP and
133 documentation tests passed without skips. The 1,017-file digest is
`17bfd3d8cfc470f842cb84ae4ae631cfb3d758b31f746c9222fe06e1872c3fcd`.

## 2026-12-30 · Full verification

Reviewed revision `f5d6b9671663a12ea0fb5019a4a6fd58fcea0d97`, macOS arm64,
JDK 21, GraalVM 25 on PATH. The preceding 1,017-input digest matched before and
after verification. Both hosted reviews cleared the implementation. Both
threads were resolved. The closing commit changes development records only.

- `./gradlew --continue verifyAll` passed in 8m51s. Gradle executed 34 tasks
  and reused 59. Both unpacked and installed VS Code hosts exited 0.
  IntelliJ packaging, TextMate, examples and Writerside passed despite the
  XDG_RUNTIME_DIR warning. Gradle skipped the conditional Kotlin configuration
  check and searchable-options tasks.
- The six build/test-results/test suites reported 2,038 core, 546 runner,
  18 compiler, 59 LSP, 26 IntelliJ and 133 documentation tests. No JUnit
  failures or skips. All 222 JVM conformance cases, 13 adapter checks, 47 Python
  unit tests, both structure audits and 22 audit and workflow tests passed.
- Native qualification remains scheduled for 025 by maintainer request.
  No native run, release, migration or automatic hosted CI was attempted.
  Failure metadata returned through a helper or branch can lose its type.
  Full Failure typing remains in 026. Direct handle identity follows in 031.
