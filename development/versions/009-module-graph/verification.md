# 009 — Verification

## 2026-12-28 — Review candidate

Base `ae58cb3` on macOS arm64 with GraalVM Community 25.6.5.1 and the Gradle wrapper.
Working input SHA-256 excluding development records and specifications before
and after verification was `832df92bc930e2e2c9780b4974a517650320a243e2a93a76383c9d3913a7e505`.
The [pinned scope](README.md) applies. Later numeric and absence plans leave
the module acceptance criteria unchanged. [RFC 003](../../decisions/003-linked-module-bundles.md)
has conditional approval. Contract 10 needs a separate maintainer update.

- The 008 launcher rejected the import example with a syntax error. Ran
  `:relang-core:test` with FunctionRecursionTest, ModuleLauncherTest,
  ModuleLinkerTest, LinkedEntryTest, NamedEntryTest and DurableWorkerTest.
  Independent reviews found alias identity, path spelling, lexical shadowing,
  incomplete sealed exports, multiline navigation and cross-file note gaps.
  Reproduced defects, added regressions and repeated the affected reviews.
  Two aliases of a common function now produce different artifact identities.
  Checkpoint mismatches refuse both step and worker admission before effects
  (S5-IDENTITY). Both worker codecs preserve the original revision on refusal.
- `./gradlew --continue verifyFast :relang-compiler:test` passed. Reports under
  each module's `build/test-results/test` cover 1,655 core, 44 LSP, 68 docs and
  17 compiler tests, no failures or skips. All 146 JVM conformance cases
  passed including 15 module cases. The Python adapter has 12 passing tests.
- Earlier focused `:testVSCodeHost` passed unpacked and installed modes.
  `:relang-intellij:test :relang-intellij:buildPlugin` passed 14 tests and
  packaging. Definition navigation covers module symbols. IntelliJ provides
  lexical support. Local variable navigation remains outside this increment.
- Pending on the final candidate are `verifyAll` with Writerside and editor
  hosts, and `verifyNative` including relocated programs and the reference
  runner. No release qualification requested.

## 2026-12-28 — PR #56 follow-up

Tested the working changes over `51213e4` on the same macOS arm64 toolchain.
Input digest before and after the run, using the same exclusions, was
`849888f21581e9f0c415e27828ba5a7fc83ae1e6df090fa88d054bb020086807`.

- Reproduced namespace-qualified block return failures, invalid bytecode
  locations after lone carriage returns and a misleading second LSP error
  after bundle load failures. Added regressions and corrected the CALL
  inventory. Targeted parser, bytecode and LSP tests and independent
  follow-up reviews passed.
- `./gradlew --continue verifyAll verifyNative` passed in 11m48s. Both
  launchers passed all 146 cases. Both VS Code host modes, grammar, plugin
  packaging, Writerside, standalone compilation and runner tests passed.
  Standard JUnit reports show 1,657 core, 17 compiler, 68 documentation,
  46 LSP and 14 IntelliJ tests. Gradle reused the current LSP and IntelliJ
  test outputs. Native reports show 12 standalone, 15 bytecode and 20
  interpreter tests. No JUnit skips, errors or failures.
- LinkedEntryTest checks distinct module paths at private suspension sites
  after reload. CheckReference deleted the source files, restored the two
  private helpers on successive resumes and returned 42. A relocated
  executable ran without its dependencies on disk. Earlier pending checks
  are complete. This satisfies conditional maintainer approval for RFC 003.
  Contract 10 still requires a separate canonical update. No release run.
