# 015 — Verification

## 2026-12-29 · Initial reproduction

Using the verified 014 launcher from `6461e08` (merged as `62caac9`),
`relang-runner/build/install/relang-core/bin/relang-core test.re` returned
true for both the shared pair equality case and the unequal trees
`((1 & 2) & 3) == (1 & (2 & 3))`. Bare `let p = 1 & 2` also ran.
A Pair alias and a product loop binding both triggered RL1001. These
gaps require implementation and verification under [012](../../decisions/012-ordered-products.md).

## 2026-12-29 · Review candidate

Based on `62caac9`, macOS arm64, JDK 21. The 854 non-tracking files
outside development and specs had the same SHA-256 aggregate before and
after verifyFast, `374316eff64f695c858603080700ad9d9d678ebb5024f65d6202eba7b050e902`.
Hash sorted repository-relative paths, a NUL and the SHA-256 bytes of each
tracked or non-ignored file (link text for symlinks).

- Initial integration failed on five core cases, two worker expectations
  and handles/returned-join. Preserve script constructors distinct from
  intrinsic annotations, resolve alias casts, validate altered frame slots
  and group opaque joins correctly. The rerun of core, ModuleLauncherTest,
  DurableWorkerTest and RunnerSessionTest passed. The returned join passed
  in isolation and in the full JVM corpus.
- Independent review reproduced lost correlation in optional pairs, missing
  per-binding warnings, a stale default argument flag during a later
  suspension and exponential expansion through aliases and inferred pairs.
  Regression tests cover each. Rechecking the 35-level examples now reports
  RL2020 at the twelfth doubling. The checker caps expanded types and join
  metadata at 4,096 nodes and 128 levels. The editor suppresses the shared
  var replacement when another component is assigned.
- `./gradlew --continue :relang-runner:test --tests '*GoldenRecoveryTest'`
  passed 46 cases including process interruption and fresh reads in JSON
  and Protobuf. The worker retains a pair while pay suspends and a nested
  product through signal and timer delivery. The final tree, sends, provider
  effects and consumed results match across interruptions.
- `./gradlew --continue :relang-lsp:test :relang-intellij:test :relang-docs:test testVSCodeHost`
  passed before the final inferred-type guard, including installed and
  unpacked VS Code. Repeat editor qualification on the final candidate.
- `./gradlew --continue verifyFast` passed in 5m57s. Core 1,766, runner 513,
  LSP 49 and documentation 98 JUnit tests, zero failed or skipped.
  JVM conformance 164/164 including diagnostics, ordered pairs, two
  suspensions and imported types. Adapter 13 and Python 42 passed.
  Unchanged tasks could reuse outputs.
- Skill and roadmap structure passed, as did 28 supporting script tests.
  Specification fingerprint and history checks passed. The protected
  conformance matrix is unchanged.

Full verification, CI, PR review and native qualification remain open.
Cross-type equality restrictions belong to 022. The new products compare
by tree shape under the current equality rules.
