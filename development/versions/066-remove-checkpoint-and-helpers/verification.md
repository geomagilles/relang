# 066 — Verification

## 2026-12-29 · Integrated implementation

Base `e9f5f99`, macOS arm64, JDK 21, GraalVM Community 25.6.5.1+2.1.
Before and after the fast run the 763 sorted non-ignored path and content inputs
outside development and specs had digest `d10d18128d5236c41a200b16fda0d153c9db3551f7b2fadaa6e7b105ea1a1abe`.

- The installed 063 launcher accepted the two built-ins and both manual stop spellings.
  It rejected the legal local name in functions/released-names. On 066 that case returns
  41 and the four unbound cases report RL2002 or RL2004 with the expected widths.
- `./gradlew --continue verifyFast` passed in 3m04s. 17 tasks executed and 28 up-to-date.
  Core 1572, runner 358, docs 75 and LSP 48 with zero failures, errors or skips.
  JVM conformance passed 155/155 including alias reuse, interpolation and nested waits.
  TextMate and VS Code client checks passed. Both structure audits and 28 Python tests passed.
- Focused `:relang-compiler:test` and `:relang-intellij:test` passed during integration.
  The first runner run exposed an invalid interpolation fixture, a dynamic join with
  mismatched bindings and four missed crash hooks. After correcting the fixtures,
  GoldenRecoveryTest passed 44 cases and DurableContinuationTest passed 15.
  The real worker covers interrupted commits. The instrumented bytecode driver separately
  restores semantic protobuf state and supplies controlled replies.
- The example scanner now checks interpolation and distinguishes function parameters from
  undeclared names in sibling scopes. The resume walkthrough waits for the timer.
  Removing helper calls does not make dispatch ordinals contiguous. A stricter check
  failed generatedFailuresReplayAcrossReloadsAndStayDistinct because guest failures also
  allocate IDs. The test verifies ordinals 1 and 3 with stable replay across reloads.
- In experiments/native-runtime, `./build.sh benchmark && ./check.sh benchmark` passed on
  the integration build before final test and comment edits. Checked graph recovery, both
  library variants, workflow restarts and refusal of altered artifacts. No throughput claim.
- The [approved scope](README.md#acceptance) keeps ReLang-step/6 and contract 08 layouts.
  New artifacts write false in the reserved slot. Refuse manual stops before effects.
  Restore the matching build and store together. No migration or release qualification.

Native qualification, full verification and hosted review remain pending.

## 2026-12-29 · Review fixes

On `2ac6e26`, `./gradlew --continue verifyNative` passed in 10m07s (27 tasks executed,
26 up-to-date). All 155 native conformance cases, 13 compiled, 22 interpreter and 15 bytecode
recovery tests passed without skips. The reference runner and native compiler checks passed.

Added coverage of reserved constant tag 2 and of both launchers' help text.
The new LauncherProcessTest failed before correcting the help and passed afterward.
The reserved tag test passed. After aligning the standalone help,
`./gradlew --continue verifyFast` passed in 57s (11 tasks executed, 34 up-to-date).
763 inputs, digest `e59140bc5f026da1fd551fd0fe27c8089c4f0d43183a6fa4eb4c4cadf69c4253`
before and after. Core 1573, runner 359, docs 75 and LSP 48 with no failures or skips.
JVM conformance passed 155/155. Native requalification including compiled help and full checks pending.

## 2026-12-29 · Final candidate

On `fd96c8168cbd0936748cac24b26c86d50c47e9c9` the 763 inputs retained the review digest
above through both runs on the same macOS arm64 toolchains. These checks supersede the
pending results above.

- `./gradlew --continue verifyNative` passed in 10m04s (26 tasks executed, 27 up-to-date).
  Native conformance 155/155, compiled 13 including standalone help, interpreter 22 and
  runner bytecode recovery 15. Reference runner, native compiler and library checks passed.
- `./gradlew --continue verifyAll` passed in 2m12s (24 tasks executed, 68 up-to-date).
  JVM conformance 155/155. Core 1573, runner 359, compiler 18, LSP 48, IntelliJ 16 and
  docs 75. No failures, errors or skips in either set of JUnit reports.
  The installed and unpacked VS Code extension, TextMate and Writerside checks passed.
- GitHub Verification passed. Claude confirmed both review fixes with no open findings.
  Tracking-only updates still require hosted checks. No release qualification.
