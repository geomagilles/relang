# 020 — Verification

## 2026-12-30 · Baseline

At 3066b4f, the JVM parser rejected `[10,20][-1]` and list append (RL1002)
and optional indexing (RL1001). It accepted `[1,]` and unconstrained `[]`.
The original TextMate grammar split `?[` into two tokens.

## 2026-12-30 · Focused integration

macOS arm64, Gradle on JDK 21, GraalVM 25.6.5.1. Development builds on
3066b4f with the 020 working diff. These are intermediate checks.

- `./gradlew --continue :relang-runner:installDist :relang-core:test --tests '*ListAccess*' :relang-runner:test --tests '*.WorkerPanicTest' :relang-lsp:test :relang-intellij:test testVSCodeHost` passed in 1m34s.
- `./gradlew --continue :relang-runner:installDist :relang-docs:checkExamples :relang-runner:test --tests '*.GoldenRecoveryTest.restoresTheUpperBound*' --tests '*.DurableContinuationTest.restoresListSelectors*'` passed in 16s. The fresh worker
  reopens after a missing lower bound and a suspended upper bound. The four-wait
  CLI case returned 0/7/30. The module case returned Ada/Lin.
- The initial CLI probe accepted an unconstrained empty list. After the first
  context check it produced RL2001 at the literal. Both assigned-empty-list
  and traversal-item-provenance still passed unchanged.
- Local review reproduced falsely accepted bounds sites on a type and on
  literals after declarations. Validate parsed operators, including nested
  interpolations in imported modules. Reject a two-unit LIST_BOUNDS span
  even without source. `./gradlew --continue pythonTest` passed 44 tests.
- Open slice bounds with an ungrouped default and unused empty product
  components were initially accepted. The first ListAccessSyntaxTest run
  also reported the closing bracket instead of the trailing comma.
  The worker suite passed with a typed reply and a single terminal panic
  after reopening JSON and protobuf stores.

Full checks, hosted review and final evidence are pending. Native qualification
is grouped in [025](../025-transfer-boundary/plan.md).

## 2026-12-30 · Integrated review candidate

Base 3066b4f, 969 inputs, SHA-256 `fb954371ec2991bef981962e7ccb0f917be5e4ac16044724d29326024d81f86f`.
Hash sorted tracked and nonignored untracked paths outside development and specs
using path bytes, NUL and the binary SHA-256 of contents or link target.
The digest matched before and after the second run.

- `./gradlew --continue :relang-runner:test --tests '*.WorkerPanicTest'`
  passed in 18s. Process termination before and after the checkpoint write
  preserved one LIST_BOUNDS outcome under JSON and protobuf. Replaying a receipt
  kept the same identity and emitted no new speculative request.
- The first `./gradlew --continue verifyFast` failed in ListAccessTypeTest
  on a reassigned empty list. The checker was compiled before the final
  projection fix. After rebuilding, the CLI accepted the typed component
  and still rejected an untyped sibling. Grouping and skipped-branch probes
  now fail at the intended sites. Parser tests check the comma itself.
- The second `./gradlew --continue verifyFast` passed in 7m16s with 205 JVM
  cases, 13 adapter checks, 44 Python tests, 1,973 core, 536 runner and
  119 documentation tests. No JUnit skips or failures in these suites.
  Independent reviews cleared the corrected cases. Full verification and
  hosted review follow. No native run.
