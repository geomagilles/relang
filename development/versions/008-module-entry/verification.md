# 008 — Verification

## 2026-12-28 — Named module entry

Based on `2a80c72`, integrated by `775156e`. Trees agree outside the
protected specifications. The pinned module and host rules at `2f7998c`
still apply. Environment: macOS arm64, GraalVM Community 25.6.5.1, Gradle
wrapper. See [RFC 002](../../decisions/002-named-entry-contracts.md).

### Reproduction and focused checks

- The installed 007 CLI rejected `--root` and `--entry`. A disposable
  compiler probe passed the source itself to Native Image as the output.
  The new launcher resolves `shop.orders.total` and returns 3. Compiler
  tests cover explicit, implicit, hard-link, symlink and ambiguous parents.
  Compilation publishes to a fresh destination using a hard link.
- ModuleSourceTest checks constants, interpolation, locations, visibility,
  duplicate declarations and script compatibility. FunctionParameterTest,
  module tests, compiler tests, LSP and documentation checks passed.
  `verifyFast` passed all 138 JVM cases, including seven module cases.
- Independent review found duplicate field admission through both source
  and Protobuf, a JSON tag collision with the record name Product, output
  aliasing, and TextMate keyword handling in scripts. Regression tests
  reproduced the defects. Targeted reruns and follow-up reviews passed.
  A second compiler example now names a different output file.
- NamedEntryTest rejects incorrect numeric tags, missing values, hidden
  handles and requests supplying values on resume. It reloads the compiled
  module during a suspended default before delivering the original reply.
  ModuleLauncherTest checks changed entry and input rejection before copying
  or replacing saved state. No migration guide or cross-release tests are
  required under the pre-release policy.

### Integrated verification

`./gradlew --continue verifyAll verifyNative` passed in 10m50s on the
working changes. The input digest excluding development records and
specifications was identical before and after the run:
`950cfc2c663ec9fbe938e50df11d08a6cadfbbafc21ebbb38c2f5b5b8a230a68`.

- All 138 conformance cases passed on each launcher. The standard JUnit
  reports cover 1,624 core, 40 LSP, 14 compiler, 66 docs and 13 IntelliJ
  tests. Both VS Code phases, grammar tests, packaging and Writerside passed.
- Native JUnit reports cover 12 standalone compiler, 15 bytecode and 20
  interpreter tests. No JUnit skips or failures. See module reports under
  `build/test-results/`. Both compiler launchers preserved the source and
  produced distinct executables. Standalone execution after relocation
  checked numeric tags, suspended and returned 45 after restoration.
- The reference runner resumed a named checkpoint after source deletion.
  The Float entry produced a single correlated command and returned 42.0.
  Mismatched tags left no execution. Both event orders and restart checks passed.
- The maintainer approved RFC 002 conditional on passing checks. These
  results satisfy the local checks. The canonical update to contract 10
  remains with the maintainer. The 020 and 021 planning merges do not
  change 008 inputs. No release qualification was requested.
