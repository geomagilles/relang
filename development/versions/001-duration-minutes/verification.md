# 001 — Verification

## 2026-12-27 — Migration and focused checks

Base and fallback build source `178d68c5581df6060c1df729d27c6e1412453fcd`
(`origin/specs`). No specification changes from the [scope pin](README.md).
The [000 evidence](../000-baseline/verification.md) covers the prerequisite.
Local macOS arm64, Gradle 9.9.4, GraalVM Community 25.6.5.1 with the JDK 21
toolchain, Node 24.22.1 and npm 11.19.1.

Before changing the lexer, the installed JVM launcher returned 7 for `let m = 7; 1m`
and 5 for `let more = 5; let ore = 6; 1more`. It diagnosed an unbound name
at 1:16 on the overflowing minute source. The focused command in the [plan](plan.md)
failed 11 of 13 tests. An adapter probe accepted RL2021 paired with another error's
location. The new tests reject that combination and mismatched caret widths.

After the change, `./gradlew --continue verifyFast :relang-lsp:installDist` passed.
The JVM launcher passed 39 cases. See [fixtures](../../../conformance) and
`relang-core/build/test-results/test/TEST-com.relang.nodes.*.xml`.

| Case | Expected and observed |
| --- | --- |
| primitives/minute-bound, minute-prefix, minute-split | Duration printed as `1min`, residual `ore` read as 6, explicit newline retained 7 |
| primitives/minute-double-separator, diagnostics/minute-separator | Both builds retained Int `1__0` followed by `m`, returning 7 or RL1001 at 1:31 inside parentheses. Recheck the new integer split in 002. |
| DurationLiteralTest (13) and diagnostics/minute-overflow | Millisecond values through the largest whole minute, exact RL2021 including separators, CLI columns 1–16 on the first overflowing minute |
| GoldenRecoveryTest (21) | Four new combinations of JSON or Protobuf and `1m` or `1min`. One timer created at 1,000 ms, pending at 60,999, fired once at 61,000 in a child JVM. The saved operand and local each retained 600,000 ms, matching the control. |

The checker and lowering use the same decoder. Duration constants need no new
lookup, effect or emission rule. No new suspension site, persisted field, runtime
tag or ABI change. Keep the matching worker build for existing snapshots.
The step API has no timer input. Its rejection is checked separately from managed
recovery. The LSP offers diagnostics and selected fixes. Hover and hints remain
outside its advertised capabilities. IntelliJ provides TextMate and structural
editing. No duration-specific automatic fix would preserve every adjacent name.

## Independent review

Separate reviewers covered semantics and migration, the core pipeline, durability
and native hosts, editor and documentation behavior, and test discovery.
Reproduced missing scopes after adjacent durations and fixed numeric and identifier
matching. Added tokenizer regressions, corrected the standalone test command in
the conformance guide and required the focused duration suite in Gradle.

## Integrated checks

`./gradlew --continue verifyAll` passed in 7m23s (57 tasks executed, 35 reused).
The editor changes during this run required another pass. Independent re-review
confirmed the new scopes and checked 864 combinations. Guarding numeric starts
against repeated searches inside a digit run reduced the time to tokenize
6,000 digits from about 600 ms to under 1 ms in the local probe.

| Boundary | Expected and observed | Evidence |
| --- | --- | --- |
| JVM and native file execution | 39 cases each with exact output, status and located diagnostics. Three adapter regressions passed. | `conformanceJvm`, `conformanceNative`, `testConformanceAdapter` |
| Native compiler | `primitives/minutes-separated` built and printed `Result: 10min`. Overflow failed compilation with RL2021 at 1:1. | `:relang-compiler:nativeCompilerTest`, `relang-compiler/build/tmp/nativeCompilerTest/` |
| Step library and external runner | Same pure fixture returned typed 600,000 ms and no commands. Rejected managed timer before writing workflow state. Both reply orders and restart checks passed. | `:relang-native:runnerTest`, `CheckReference`, `CheckEvents`, `CheckVersions` |
| LSP and VS Code | RL2021 at UTF-16 [0,16), shifted after emoji over TCP. Edits cleared errors. Unpacked and clean-profile installed VSIX tested activation, restart, scopes and fixes. | `ReLangLspSessionTest`, `testVSCodeHost` with temporary 241-file package |
| TextMate and IntelliJ | Exact duration spans in seven examples. Packaged grammar matched shared source, folding and delimiter checks passed. | `testVSCode`, `ReLangEditorTest`, `relang-intellij/build/distributions/` |
| Documentation | 25 examples including duration migration, 181 Writerside inspections passed. | `DocumentationTest`, `relang-docs/build/writerside/output/report.json` |

## 2026-12-27 — Final local verification passed

The final `./gradlew --continue verifyAll` took 2m39s, with 17 tasks executed
and 75 up to date. The 433 implementation inputs on top of the base above
had digest `aa03d988227e65943ae9ef6d1011802ae7dbdff5279f19b18feaeb6e483694d9`
before and after the run, using the [000 method](../000-baseline/verification.md).
Only development records changed afterward. The worker identity is
`499da9deff3070d14f54ca41a4e002a213f1186f64cc0c48e331f380882087f8`.

Both launchers, the runner, native compiler samples, VS Code hosts, tokenizer,
adapter tests and Writerside ran again. Inspected the reused JUnit XML under
each module's `build/test-results/`. All 1,461 executions passed with no
skips, failures or errors (core 1,368, native bytecode 14, compiler 19, native 19,
docs 25, IntelliJ 4, LSP 12). IntelliJ ran against the updated grammar in the
first full run. Gradle skipped the conditional Kotlin configuration error task
and disabled searchable options tasks. Neither supplies a required test.
TextMate uses the npm tokenizer and editor hosts in place of a Java test suite.
The specification fingerprint and historical range checks are separate from
the implementation digest.
