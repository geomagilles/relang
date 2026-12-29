# 017 — Verification

## 2026-12-29 · Baseline

On macOS arm64, the installed JVM launcher from 016 rejected
`sealed type S = A | B` at 1:8 with RL1001. The base is `a85d09f`.
The declaration grammar and §4.5 are unchanged since the pin. Retain the
reserved `None` binding rule from 015. Native qualification for the batch
is scheduled on the reviewed 025 candidate at the maintainer's request.

## 2026-12-29 · Review candidate

Working tree over `a85d09f`, macOS arm64, Java 21 and GraalVM 25 on PATH.
Final input digest `eef7468c6ae95a99a0ad2b57df764c11a74a0db42b10ea69e2b5b6aefd7584e8`
(908 files outside development and specs, SHA-256 over sorted Git paths, NUL and
raw SHA-256 of contents, including nonignored new files and symlink targets).

- `./gradlew --continue :relang-runner:test --tests '*.ModuleLauncherTest.restoresTheQualifiedVariantBehindAnImportedConstructorAlias' :relang-core:test --tests '*.ModuleLinkerTest' --tests '*.SealedVariantTypeTest'`
  passed. Both codecs returned `left.B { n: 42 }` from a new JVM. GoldenRecoveryTest
  also checks one send, effect and acknowledgment per invocation. SealedVariantTest
  rejects foreign tags, forged locals and handles hidden in inactive alternatives.
- `./gradlew --continue :relang-lsp:test testVSCodeHost :relang-intellij:test verifyFast`
  passed verifyFast and IntelliJ. Only the additional testVSCodeHost failed on a
  relative link in the extension README. Replaced that link with a runnable example
  during the run, the only change since digest `3c55eba46d4af9b14001cf705a2b95560b1bc19c64197fe70df8d11b5e460e31`.
  The example returned `decisions.Declined { reason: no }`. Reran
  `npm run test:host` in relang-vscode. Unpacked and installed extensions passed.
- 1,842 core, 524 runner, 55 LSP, 21 IntelliJ and 108 documentation tests passed
  without skips (build/test-results/test in each module). All 182 JVM cases and
  13 adapter checks passed. Includes six new cases for missing, repeated and open
  declarations, both constructors and two restarts.
- Early LSP integration failures exposed response serialization, an invalid diagnostic
  fixture and completion on incomplete references. Reviewed fixes cover referenced
  expressions, aliases, namespace shadowing, UTF-16 offsets and a real imported
  `_cursor` variant. IntelliJ uses TextMate locally. LSP completion was tested
  over the protocol and VS Code.
- Full verifyAll pending review. Native compiler, interpreter, reference runner
  and installed Python checks are registered for the end of the batch.

## 2026-12-29 · Review corrections

Over `612f272`, 908 inputs as above,
`3023a4c7547a5a8d2d3e02eb27e6bdd880cb8de8f0254ed78c869742c8e97162`.
`./gradlew --continue :relang-lsp:test :relang-core:test --tests '*.ModuleLinkerTest' --tests '*.SealedVariantTypeTest' --tests '*.ModuleSourceTest' :relang-runner:installDist`
passed 43 core and 56 LSP tests without skips. The eight family cases in
conformance/check.py passed on the rebuilt JVM launcher. The remaining suites
will run with verifyAll on the reviewed candidate.

Public aliases to foreign members count toward complete exports under modules §9.
Test combined explicit and aliased exports and private chains. Distinguish invalid
parents, missing records, signals, visibility and omitted members, including source
spans across whitespace. Complete unfinished aliases and field types, including
the final alias in a group. Only the editor's root declaration probe defers
export completeness. Normal linking and imported modules still enforce it.

## 2026-12-29 · Namespace and union review

Over `c0b6228`, 908 inputs,
`8cad13d2a17bd708ca47694c69e22d0a2da7e8f0bca25b7b7757a2e94bb66fc5`.
Repeated the preceding Gradle command with `:relang-docs:test` and the
eight CLI cases. All passed, including 43 core, 56 LSP and 108 documentation
tests with no skips. Complete families remain reachable through exported
namespaces, including nested paths. Mere imports do not expose them.
The reference explains private shortcuts. Completion covers union members
in alias targets and fields, with list and product controls.

## 2026-12-29 · Full verification

Reviewed revision `d2f5b5481c744c29ec338a2ea3266c5e96eab0ec` on macOS arm64,
JDK 21, GraalVM 25 on PATH. The preceding 908-input digest matched before
and after verification. The final commit changes development records only.

- `./gradlew --continue verifyAll` first failed after 8m05s solely in the
  VS Code host. The editor closed before a replacement in the earlier statement
  tests (run.cjs line 158). The same command on the same checkout passed in
  3m40s, with 14 tasks executed and 79 up to date. Both VS Code modes exited 0.
  The cause of the intermittent closed editor is unknown.
- The six build/test-results/test suites reported 1,844 core, 524 runner,
  18 compiler, 56 LSP, 21 IntelliJ and 108 documentation cases. No JUnit skips
  or failures. All 182 JVM conformance cases, 13 adapter checks, 43 Python
  unit tests, grammar, packaging and Writerside checks passed. Gradle skipped
  the conditional Kotlin configuration check and searchable-options tasks.
- Both structural audits and all 22 Python audit and workflow tests passed.
  No automatic hosted CI. Native qualification remains deferred to 025,
  including CheckReference, compiledProgramTest, nativeCompilerTest,
  conformanceNative and Python's installed library tests. This is JVM evidence
  for 017. No release or cross-version migration was attempted.
