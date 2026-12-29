# 016 — Verification

## 2026-12-29 · Baseline

With the qualified 023 JVM launcher (merged as `2879775`), a named Pair call failed
with RL2004, the field default in `type P { x: Int, y: Int = 2, z: Int? }`
failed with RL1001 and `P { x: 1 }` still constructed a record.

## 2026-12-29 · Review candidate

On macOS arm64 with Java 21 and GraalVM 25 on PATH, `./gradlew --continue verifyFast`
passed in 6m02s. Over `2879775`, the 885 files outside development and specs had the
same SHA-256 aggregate before and after the run
(`1ec43fc31033fb89880b96b9f51eb4b2ceae1eb90ffeff15371d962d3f62394b`).
Hash sorted repository-relative paths, a NUL and each file's SHA-256 bytes, using
link text for symlinks. Count tracked and non-ignored files.
Core 1825, runner 520, LSP 53 and docs 107 passed without JUnit skips. All 175 JVM
cases, 13 adapter checks and 43 Python unit tests passed.

The first focused runs exposed misplaced script type declarations, a stale brace
fixture and an incorrect expected column. The missing-field location in interpolation
used the wrong input stream. After reproducing the truncated underline, tests now
cover the entire name after an emoji. The 20 IntelliJ tests passed after using
the existing equal-width surrogate workaround for the IDEA 2024.3 token test.
`testVSCodeHost` passed in installed and unpacked modes with the original emoji.
RL2011 already had no brace scan on this base. Tests verify no guessed insertion
and reparse RL2023 labels for the same signature and result.

Full verification, installed hosts on the final candidate and native qualification remain pending.

## 2026-12-29 · Review corrections

At `d6c0545`, returning a replacement record from a default caused `P(y: 9).y`
to yield 5. Reject early return and failure propagation from defaults with RL2020.
RecordConstructionTypeTest covers both, including interpolation, and retains returns
inside ordinary functions and caller arguments. ControlHeaderParsingTest bounds
ANTLR full-context lookahead for nested control headers without a time threshold.
In single launcher runs with 40 levels and 50 increments per level, `if ok` went
from 2.74s to 1.11s and `if yes()` from 2.70s to 0.44s. All yielded 2000.
These observations do not establish linear parsing time.

The first grammar edit required a preview feature on Java 21. Using standard
instance checks instead, `./gradlew --continue :relang-runner:installDist :relang-core:test :relang-lsp:test :relang-docs:test conformanceJvm`
passed, including all 175 cases. Full and native checks remain pending.

## 2026-12-29 · First full qualification

Qualified `e4fba50c0a8e21a2708694dc5965dbc93befc6a6` on macOS arm64 with Java 21
and GraalVM Community 25.6.5.1. Before and after verification, the same method
above gave 886 inputs and `f11f3ecd32e0fde27f109ce3a5320b86ffebfaad277f428f300dce761091268d`.
The [review and CI](https://github.com/geomagilles/relang/pull/78) cleared both fixes.

- `./gradlew --continue verifyAll` passed in 7m27s, 59 tasks up to date. JUnit
  passed 1828 core, 520 runner, 18 compiler, 53 LSP, 20 IntelliJ and 107 docs.
  Passed 175 JVM cases, 13 adapter checks, 43 Python unit tests, packaged editor
  verification and Writerside. Gradle skipped the conditional Kotlin configuration
  diagnostic and three searchable-options tasks. No JUnit skips.
- `./gradlew --continue --parallel --max-workers=4 :relang-native:runnerTest verifyNative`
  then passed in 12m13s, 36 tasks up to date. All 175 native cases and 78 installed
  Python tests passed. Native JUnit passed 16 compiled program, 22 interpreter and
  16 runner cases with no skips. Both compiler paths, CheckReference and managed
  C checks passed. Standalone and editor tests exercise selected cases.
- RecordConstructionTest checks operation order, typed fields and omitted arguments.
  GoldenRecoveryTest reopens both JSON and protobuf stores after each provider
  reply. DurableContinuationTest checks interruption in argument two and a default
  in fresh JVM, native and mixed processes. Existing record and function frame
  encodings suffice. No format changes, release or older runtime comparison.
- Both structure audits, 26 Python script tests, protected fingerprint, history and
  range checks passed. Later development-only edits retain the qualified inputs.

## 2026-12-29 · Reopened after namespace review

On `3670fe8`, a parameter named after an imported namespace triggered RL1001
for `if xs.any { it == 1 } { return 1 }`. ModuleLinkerTest now exercises such
a local traversal in both statement and expression headers and in a loop.
The first parse keeps the predicate available until the shadowing pass.
After the failing reproduction, `./gradlew --continue :relang-core:test --tests '*.ModuleLinkerTest' --tests '*.ControlHeaderParsingTest' --tests '*.RecordConstructionTypeTest' --tests '*.RecordConstructionTest' :relang-lsp:test`
passed. Both full gates must run on the updated parser before closure.

With both the collection and its item shadowing imports, a second reproduction
read the imported false constant instead of the local true field. Both implicit
and explicit parameters returned 0 before correction and 1 afterward.
`./gradlew --continue :relang-runner:installDist :relang-core:test :relang-lsp:test conformanceJvm`
passed all 176 cases, including modules/shadowed-traversal.

At `a88fc9b`, a folded `cfg.ok` header still triggered 7072 full-context
lookahead operations on 833 input tokens. ControlHeaderParsingTest now models
the folded ID and passes with the same bound as ordinary identifiers. Keep the
exception for paths ending in any, all or find, which may be shadowed traversals.
An imported constant ran at depth 40 with 2000 increments in 1.25s locally.
The same core, LSP and JVM conformance command passed again (176 cases).

## 2026-12-29 · Final candidate after namespace fixes

On `78736a581bc10ca4f089067766f3f52e724df1fc`, both corrected reviews and Ubuntu
CI were clear. The same macOS toolchains and digest method gave 890 files and
`9d9ab123ba851900d2aac5bd109aace871a3275e580488807756ee7fe78bad80` before
and after qualification. Repeat results supersede the first full run for this candidate.

- `./gradlew --continue verifyAll` passed in 7m36s, 58 tasks up to date. All 2546 JVM
  JUnit tests passed with the same per-module counts and conditional Gradle skips as
  before. Both VS Code modes, IntelliJ, Writerside, 13 adapter checks, 43 Python unit
  tests and 176 JVM cases passed.
- `./gradlew --continue --parallel --max-workers=4 :relang-native:runnerTest verifyNative`
  passed in 12m20s, 36 tasks up to date. All 54 native JUnit cases, 78 installed
  Python tests and 176 native cases passed. No JUnit skips in either run.
  modules/shadowed-traversal returned 3 on both interpreters. Same host scope
  and release limitations as above. The remaining commit updates records only.
