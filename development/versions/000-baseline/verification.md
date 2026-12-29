# 000 — Verification

**Passed on 2026-12-27.** See the [work plan](plan.md).

## 2026-12-27 — Initial audit

Clean implementation and specification revision `76edd3ec40d9667c4bae6f9b7b656559bdaf4f43`, macOS arm64,
GraalVM Community 25.6.5.1, JDK 21 Gradle toolchain, Node 24.22.1 and npm 11.19.1.
Initial specification fingerprint `253982523b2e9f454247c1dbff2b997656930f9b2ac2ad664716690b86cc39fd`.

The initial aggregate was `./gradlew --continue build :relang-core:nativeBytecodeTest :relang-native:stepLibrary :relang-docs:buildDocs`.
There was no full verification task. Independent checkout probes found the following gaps.

- The JVM CLI exposed a NumberFormatException for 9223372036854775808, wrapped 9223372036854776s
  to a negative duration and rendered interpolated 1e30 as 9223372036854775807.0.
- The distributed compiler fat JAR lost Truffle multi-release metadata. The reference host had
  interoperability probes but no command loop CLI.
- VS Code npm clean install, lint and packaging passed (241 files). Missing editor host, protocol
  and tokenizer tests prevented functional sign-off.
- The Gradle documentation task printed instructions. Of 20 standalone probes of published ReLang
  fences, 18 exited with errors and two returned 0 without calling the declared function.
  This probe includes fragments, so it measures standalone usability only.

The original Gradle command succeeded in 5m31s. JUnit reported 1,216 core, 14 separate
native continuation, 18 compiler, 19 native interpreter and 9 LSP tests with no failures or skips.
IntelliJ, documentation and TextMate Java test tasks had no sources. The original host probes
`./build.sh events && ./check.sh events` passed in `experiments/native-runtime` in isolation.
The initial Docker render flagged 20 unsupported syntax highlighters (CDE016).

Both original file launchers passed 14 of the first 18 shared cases. Each failed
`primitives/minimum`, `primitives/interpolation`, `diagnostics/overflow` and `diagnostics/duration`.
Both integer boundaries exposed host parsing errors. The isolated native compiler launcher
also failed to build because the language provider lacked build-time initialization.

## 2026-12-27 — Repairs and retests

- Rebuilt with `./gradlew --continue :relang-core:test :relang-core:installDist :relang-core:nativeBytecodeTest :relang-native:test :relang-native:stepLibrary`.
  All suites passed. Both file launchers subsequently passed all 25 [cases](../../../conformance/README.md).
  The loader rejected eleven malformed expectations and a missing source in a separate probe.
- The distributed compiler now preserves the original runtime JARs. The installed launcher
  compiled Fibonacci with CRLF and no trailing newline. The launcher JAR compiled the shared
  nested case. An independent native compiler run rejected RL1001 and RL2001 samples with status 1.
- The first `./gradlew --continue verifyAll` ran for 5m07s. VSIX packaging was the only failure.
  The new relative README link could not be resolved by vsce. The repository link now resolves
  outside the checkout. A separate `npm run test:host` passed after this change.
- The plain JDK 21 fast run exposed a Python 3.9 parsing error. Replacing the structural match
  in the loader allowed `./gradlew --continue verifyFast` to pass on Corretto 21.0.6,
  macOS Python 3.9.6 and Node 24, with GraalVM removed from PATH.
- Independent editor probes exercised RL2021 over TCP and in a VSIX, followed by a correction
  to the signed lower bound. Independent runner validation rejected eleven malformed event scenarios.

## Tested inputs

The branch started at the initial audit revision. The implementation and tests were uncommitted during verification.
The following digest identifies the working files used for the integrated run, including new files.
The target pin and specification fingerprint remain as recorded above.

- Gradle 9.9.4, GraalVM Community 25.6.5.1 for JAVA_HOME and GRAALVM_HOME, JDK 21 toolchain,
  Python 3.13.9, Node 24.22.1, npm 11.19.1, VS Code 1.150.0, IntelliJ IDEA Community 2024.3.7.1,
  Docker with `jetbrains/writerside-builder:2026.08.0328` (linux/amd64).
- Worker runtime identity `a31da7399cd76bb30822ce7370d225f3ab7dc4bd260f072d6d661eb03dd805e5`.
  The step library remains at ABI 1, runtime 0.1.0.
- Input digest `b7c306c4eec165229557534f6fd255b095b0e0e13b7216d66bce7b20428d5efe` for 397 files.
  Take unique byte-sorted tracked and non-ignored untracked paths from
  `git ls-files -z --cached --others --exclude-standard`. Exclude development/ and specs/.
  For each existing file append path bytes, NUL and the binary SHA-256 of its contents
  (link target bytes for symlinks). SHA-256 the concatenation. This excludes the evolving
  verification notes and keeps the specification check separate.

## 2026-12-27 — Full verification passed

`./gradlew --continue verifyAll` completed in 1m43s. Gradle executed 20 tasks and reused 71
up-to-date outputs. The input digest matched before and after the run. The seven JUnit reports
below total 1,311 passing test executions, including the dedicated native rerun. Zero failures,
errors or skips. Counts are executions and include parameterized and dynamic tests.

| Task | Passed | Final run | Evidence |
| --- | ---: | --- | --- |
| `:relang-core:test` | 1,224 | Reused after core rebuild | Includes 17 GoldenRecoveryTest, 56 DurableWorkerTest and 17 StepProgramTest cases. |
| `:relang-core:nativeBytecodeTest` | 14 | Reused after core rebuild | DurableContinuationTest covers operand order, repeated suspensions, invalid state and mixed-process restoration. |
| `:relang-compiler:test` | 19 | Reused from first full run | CompilerTest and CompiledProgramTest cover rejection, standalone compilation, source identity and fresh-process resume to 20. |
| `:relang-native:test` | 19 | Reused after interpreter rebuild | NativeInterpreterTest includes JVM/native signal and timer exchange. |
| `:relang-lsp:test` | 10 | Reused after plain JDK 21 run | Real TCP initialization, versioned edits, UTF-16 ranges, RL2021 correction, quick fix, close and shutdown. |
| `:relang-intellij:test` | 3 | Executed | Test application loaded the packaged plugin. Verified bundle bytes, file recognition, highlighting, correction and folding. |
| `:relang-docs:test` | 22 | Reused after example checks | Executable examples in Writerside topics and the root and core READMEs. |

### Other checks executed in the final run

| Check | Result and scope |
| --- | --- |
| `conformanceJvm`, `conformanceNative` | 25/25 each. Includes three checkpoint transitions over two programs, exact results, exit codes and diagnostic cases. |
| `:relang-compiler:nativeCompilerTest` | Native relangc compiled hello.re. The resulting standalone executable returned 30. |
| `:relang-native:runnerTest` | Graph round-trip and eight scenarios passed. CheckReference compared both queued orders with JVM state, one completion per restart, result 705. Also exercised minimum Int, large Float interpolation, nested checkpoint, idle, unknown, sequential, failed and late delivery. CheckEvents matched native responses byte for byte. CheckVersions covered missing artifacts, redelivery and archive-only restart from 0.1.0 to 0.1.1. |
| TextMate and VS Code | Shared grammar validation, clean npm install, lint and compilation passed. Two Node tests passed with zero skips. VSIX packaged, unpacked into a temporary profile and activated in VS Code. Diagnostics, overflow correction, restart and quick fix passed. |
| `:relang-docs:buildDocs` | Docker rendered 15 topics. Writerside passed 181 inspections, zero inspection warnings or errors. |
| Verification guard | Separate negative control `./gradlew verifyFast -x :relang-lsp:test` failed with the expected missing-suite error despite existing reports. |
| Records and protection | All 20 inventory IDs map to component rows and all 16 governance IDs occur once. Specification fingerprint unchanged, clean index and worktree for specs/, empty diff against origin/specs and no new commits. |

### Reproduction and limits

Use the [checkout prerequisites](../../../CONTRIBUTING.md#verification). Inspect each module's
`build/test-results/<task>/TEST-*.xml` or `build/reports/tests/<task>/index.html`.
The [CI workflow](../../../.github/workflows/ci.yml) archives reports. The full run was local
on macOS arm64. Hosted Linux CI has yet to run. Local logs and generated artifacts are outside
version control. Primary outputs are as follows.

- `relang-native/build/native/nativeCompile/relang`, `relang-native/build/native/stepLibrary/librelang.dylib`,
  `experiments/native-runtime/build/runner/` and `relang-compiler/build/native/nativeCompile/relangc`
- `relang-intellij/build/distributions/relang-intellij-1.0-SNAPSHOT.zip`. The VS Code host test
  cleans up its temporary VSIX and profile. Run `npm run package` in relang-vscode to keep a VSIX.
- `relang-docs/build/writerside/output/report.json` and `relang-docs/build/writerside/output/webHelpRL2-all.zip`

TextMate has no Java sources. Its tokenization tests run through npm. IntelliJ's optional
searchable-settings tasks were disabled and the Kotlin configuration error task was skipped.
No required suite was skipped. Gradle emitted deprecation warnings, and the IDE and Docker
builders emitted environment warnings. All required reports and exit codes were checked.

The [compliance matrix](../../COMPLIANCE.md) identifies untested host combinations and target
differences. Baseline acceptance covers the current local execution and editor contracts.
The full cross-product of cases, target-only syntax, hosted services and distributed effects
remain outside that claim.

## 2026-12-27 — PR #33 editor review

On top of `5040f41010de7228d3485dc4a9a3459064460efb`, the local editor changes and tests
produced input digest `a21c5f5512d4ef4d134f925b4c7a6826a7eb8d1fc328e313b28682e0b883e9a8`
(397 files, same method and environment as above). The previous commit's
[hosted CI run](https://github.com/geomagilles/relang/actions/runs/52105931025) passed.

- The new tests initially reproduced three LSP test failures and the packaged extension's
  rejected restart after activation on a closed port.
- After repair, `./gradlew --continue verifyFast testVSCodeHost` passed. The 12 LSP tests
  include applied edits in multiline and inline statements, UTF-16 offsets after an emoji,
  and suppression in expression-bodied functions and parameter defaults. The packaged
  VS Code host recovered after a failed restart and a workspace port correction, then
  restarted a connected client and applied the suggested declaration.
