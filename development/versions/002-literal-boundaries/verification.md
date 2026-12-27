# 002 — Verification

## 2026-12-27 — Migration and compatibility

Stacked on [001](../001-duration-minutes/verification.md) at
`5c7eabc9738edaa2bcbf256de0c2c5e3498d720f` while its PR is under review.
The [000 baseline](../000-baseline/verification.md) is verified.
No specification drift from the [scope pin](README.md). Local macOS arm64,
GraalVM Community 25.6.5.1, JDK 21 toolchain, Node 24.22.1 and npm 11.19.1.

The 001 launcher returned 3 for `let as = 3; as`, 10 for `1__0`, 7 for the bound
`1__0m` control and accepted `let n: Int = none`. It rejected the separated
exponent and explicit cast with RL2002. The new scalar cases reserve `as`,
require separators between digits, read the residual `__0m` as 8, reject
absence at the initializer, and distinguish Float literals from Int results
in a Float slot. Existing mixed arithmetic remains until 013.

The first cast implementation serialized a new unary operator. Loading the
new module with 001's native library through ReferenceRunner reproduced
a rejection for the unknown operator. Removed that operator. The compiler
now widens a proven Int through the existing mixed multiplication by 1.0.
The binary64 conversion rounds once and the product is exact. The same
001 library ran the new `primitives/int-to-float` module, returning
`double_value: 9.007199254740992E15` without commands. No persisted opcode,
schema, runtime tag or ABI change. Keep matching builds for prior executions.
When retiring mixed source arithmetic in 013 preserve this internal widening path.

## Independent review and reruns

Review covered source semantics, migrations, core and runtime, recovery,
native paths, editors, docs and test discovery. Review identified absence
lost in branch and container joins, excessive rejection of known integer
operands, and a short diagnostic range. Added regressions and extended
the proof and type joins. Added an evaluation counter to the saved cast.
An obsolete source-location assertion failed and a concurrent failed build
removed classes during a test run. Corrected the assertion and the inaccessible
Float singleton reference, then separated the builds.

## 2026-12-27 — Candidate checks

The updated `./gradlew --continue verifyFast` passed. A final list regression
then exposed an incompatible Bool hidden by an inferred product type. Added
tests for both orders and corrected the join. The three-component product
diagnostic now identifies the absent value. Independent re-review passed
16 targeted probes. A deliberate limitation remains for nested projections
such as a field of a traversal item. The checker reports RL2022 until it can
establish an integer through the whole chain. See the language reference.

| Boundary | Case and observed result | Command or report |
| --- | --- | --- |
| JVM and native launchers | 66 cases each, no mismatches. Includes primitives/number-boundaries, exponent-separators, numeric-expected, byte-escape and diagnostics/required-int at 1:14 spanning four columns. | `conformanceJvm`, `conformanceNative` |
| Parser, checker and execution | 13 ScalarLiteralTest and 70 ScalarTypeTest checks. Unary negation binds before conversion and arithmetic follows it. Dynamic inputs remain unproven. | `:relang-core:test` |
| Recovery | GoldenRecoveryTest.restoresIntegerAndRoundedFloat saved 9007199254740993, rounded 9007199254740992.0 and the smallest subnormal. Each codec restored them in another JVM. The counter stayed at one and no commands appeared. | `relang-core/build/test-results/test/` |
| Editor hosts | TCP and installed VSIX diagnostics and edits, TextMate scalar spans, packaged IntelliJ highlighting, delimiters and folding. IntelliJ has no semantic diagnostics. LSP has no hover or hints. | `ReLangLspSessionTest`, `testVSCodeHost`, `ReLangEditorTest`, `testVSCode` |
| Native compiler and external runner | Native relangc built the conversion sample, which printed 9.007199254740992E15. The native library returned the correct double without commands and resumed durability/int-to-float with both values intact. Event orders and restarts passed. | `nativeCompilerTest`, `runnerTest`, CheckReference |
| Documentation | 31 examples and 181 Writerside inspections passed. | DocumentationTest and `relang-docs/build/writerside/output/report.json` |

## 2026-12-27 — Final local verification passed

`./gradlew --continue verifyFast verifyAll` passed in 8m43s. Gradle executed 54 tasks
and reused 38. The 491 inputs above the 001 head had SHA-256
`075a015052ee32e35e0b66438e8f5a2e5652cb3c701a5ffe82680fe82093e45b`
by the [000 method](../000-baseline/verification.md). The last test edits
landed during Gradle startup, before test compilation. Confirmed all 70
ScalarTypeTest cases in the XML. Worker build identity
`ea2409661cc8ce808ffd252391d3ce16ee0385c7d9445b1aa880ffc43070fd22`.

Inspected module `build/test-results/` reports. All 1,554 executions passed with
no skips, failures or errors (core 1,454, native bytecode 14, compiler 19, docs 31,
IntelliJ 5 reused, LSP 12, native 19). Only the Kotlin configuration error guard
and disabled searchable options tasks were skipped. The npm tokenizer and editor
hosts cover TextMate. Only development records changed after testing.

## 2026-12-27 — PR #37 review

Reproduced three failures in ScalarTypeTest on 9eb5c8e before fixing the
two regressions. Preserved implicit Unit blocks pending [005](../005-function-contracts/README.md).
The two legacy examples actually return 1 and 3. No new runtime discard
or change to explicit returns. Optional slots check sealed membership
without widening concrete alternatives. The shared types/optional-family
case returns C with m equal to 2.

Independent review caught premature widening to the parent, order-dependent
acceptance of an unrelated Boolean, and a regression with an explicit
S | None target. Stopped the superseded verification runs and repeated
the affected reviews. ScalarTypeTest now passes all 76 checks, including
both forms of match and the concrete A | C | None union. Existing limitations
remain for lists that reject differing elements before encountering none
and for nested branches already inferred as Unknown. Full type normalization
remains with 015.

Updated the README and syntax reference for function and field renames,
constructor labels, reads and calls. The migration examples produced 0
and (0 & 1). Confirmed RL2006 for arithmetic in a wildcard arm with Int?.

On the same host, ./gradlew --continue verifyFast verifyAll passed in 7m42s
with 66 tasks executed and 26 reused. The 493 inputs above 9eb5c8e had SHA-256
`89c2496c328d17acdc6f48037f60db83c9dfd0e7e9bab72e22faf614b60a9b21`
before and after testing by the 000 method. Both launchers passed 67 cases.
All 1,561 JUnit executions passed without skips, including 32 documentation
examples. All 181 Writerside inspections passed. The same Gradle exclusions
apply. Checked the installed editors, native compiler, external runner,
both reply orders and restart. Only evidence changed after testing.
