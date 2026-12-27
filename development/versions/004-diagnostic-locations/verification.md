# 004 — Verification

## 2026-12-28 — Migration and independent review

Based on [003](../003-interpolation/verification.md) at
`ea911b14353393f94e72463a07035b38eeb09aa1`. The [000 baseline](../000-baseline/verification.md)
satisfies the prerequisite. No specification drift from the [scope pin](README.md).
Local macOS arm64, GraalVM Community 25.6.5.1, JDK 21 toolchain, Node 24.22.1,
npm 11.19.1. The earlier launcher pointed at 1:1 for diagnostics/type and
2:15 in type-unicode, lacked a match location and surfaced a Java exception
on division by zero. The interpolation and silent controls already passed.

Prepared the draft outside the checkout while 003 verification ran.
The isolated copy excluded the specification tree. Its focused runs used
the production grammar, with specification tests reserved for the integrated
run. The conformance adapter passed 7 tests. Both the TCP LSP suite and 87
JVM file cases passed. Independent review covered semantics, migration,
checking, execution, persistence, host parity, tooling, examples and discovery.

- Restored the required-slot diagnostic at none when more than one arm
  mismatches. Preserved assignment wording on a product component. Added
  numeric guidance at the selected leaf. Fixed lexer spans splitting a
  surrogate pair and propagated unresolved inputs through typed aliases,
  inferred results and traversal variables. Retained independent errors.
- Corrected short-circuit operand locations. Added a resumed failure control
  and tests for a failed step leaving the previous outbox unchanged.
- Added discovery guards. Restricted code actions by kind, half-open range,
  version, URI and current text. Reviewed suggestions appear in help.
  Only deletion of a verified duplicate final semicolon is offered as an edit.
- The first IntelliJ run found the known TextMate issue after an emoji
  (offset 32 instead of 33). The installed plugin checks delimiter positions
  on the original input and TextMate scopes on equal-width ASCII. Both editor
  hosts then passed, including all nine IntelliJ tests. See [the limitation](../../../relang-intellij/README.md).

The final isolated targeted run of LocatedDiagnosticTest and ScalarTypeTest
passed. WarningPipelineTest supplies a nonfatal warning to the real checking,
rendering, lowering and execution path. The adapter and LSP use synthetic
diagnostics and a real silent success. No production warning is enabled yet.
No grammar, new suspension, persisted format, runtime tag or ABI change.
This work does not introduce durable panic records, effect traces, hover,
hints or exhaustiveness checks. They depend on later language increments.

## 2026-12-28 — Review feedback and first integration run

The first ./gradlew --continue verifyFast verifyAll run passed 87 cases
per launcher, the native compiler and runner checks. The unpacked VS Code
host exited 1 before the installed phase without a reported assertion.
This run did not pass overall. The isolated host checks had passed.

Reproduced [003 review feedback](https://github.com/geomagilles/relang/pull/38)
on a physical newline in quoted text. The two generic RL1000 errors pointed at
both quotes. The reviewer allowed this work in 004. Stop lexer recovery after
the malformed string to avoid treating a valid closing quote as a new opener.
The revised case reports one RL1000 at 1:9 with a repair. Independent review
also found an incorrect unclosed-string message after an invalid escape.
Now the escape receives its own range. Rechecked CR, LF, CRLF, EOF and
supplementary characters with StringInterpolationTest, ReLangDiagnosticsEngineTest
and the installed JVM launcher. The valid escaped backslash still works.

## 2026-12-28 — Final integrated verification

Ran ./gradlew --continue verifyFast verifyAll on the same host above 003.
Passed in 8m51s with 54 tasks executed and 38 reused. The 539 inputs by the
[000 method](../000-baseline/verification.md) had SHA-256
`1f053447d8217bb7ca0e4e8446838f63522e2c6c971f6d072c320ef2a5466a27`
before and after testing. Only development records changed after the run.

Inspected module build/test-results. All 1,609 executions passed without
skips (core 1,477 including the specification tests, native bytecode 14,
compiler 19, docs 38, IntelliJ 9 reused, LSP 32, native 20). Only the Kotlin
configuration guard and disabled searchable options tasks were skipped.
The npm tokenizer and both VS Code host phases passed, including the installed
VSIX. The earlier host exit did not recur. Writerside passed all 181 inspections.

Both file launchers passed 88 cases. The native compiler rejected the wrong
initializer at 1:14. The compiled division failure highlighted 1 / n at
embedded.re:2:13. CheckReference verified invalid input before execution,
library rejection without a new state, and preserved the outbox following a
failed resumed step. The runner matched JVM steps in both event orders and
passed restart checks. No change to snapshot policy or canonical files.

## 2026-12-28 — PR #39 review

Reproduced six lost context messages and one missing caret action above
`b12cd10f3a9a7664b6bc135920df69665ad5cbe6`. Report the type of the
selected branch using the original argument, field, return, default,
declaration or assignment wording. Reserve component wording for a list
element or product part. Independent review identified a further issue
with reordered arguments. The source label now appears in both the
explanation and help, including the built-in timer label at.

The caret may touch either edge of a duplicate final semicolon. Nonempty
selections still require a half-open intersection. Snapshot, version, URI
and reanalysis checks are unchanged. The end-caret case is covered by the
mapper test. The installed host requests the diagnostic range.
LocatedDiagnosticTest passed 16 tests and LspCodeActionMapperTest passed 11.

Final ./gradlew --continue verifyFast verifyAll passed in 8m53s with
49 tasks executed and 43 reused. The 539 inputs by the 000 method had SHA-256
`4c8d78356b5cb9d0d1d035687eb40a83ea39fa3946ccc2304b15428dc3091e26`
before and after verification. Both launchers passed 88 cases. All 1,619
JUnit executions passed without skips, including 1,486 core and 33 LSP.
IntelliJ reused the prior result. Both VS Code phases, the native compiler,
the external runner with restart and 181 Writerside inspections passed.
The same Gradle task exclusions apply. Only this record changed after testing.
