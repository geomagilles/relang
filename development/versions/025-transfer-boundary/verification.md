# 025 — Verification

## 2026-12-30 · Baseline

On 6d63fea, selected named entries checked sealed alternatives. The checker
still admitted empty lists of handles and inactive handle-bearing variants
in request arguments, and handle fields in signal declarations. A managed
reply could carry a record without checking its declaration before commit.
See the [plan](plan.md) for the combined native checks after review.

## 2026-12-30 · Focused checks on macOS arm64

Base 6d63fea, JDK 21, GraalVM Community 25.6.5.1 for Java host compilation.
The [compiled contract](../../decisions/013-transfer-contract.md) preserves
the exact numeric alternatives in linked types and the checked result type.

- `./gradlew --continue :relang-core:test --tests '*.TransferRulesTest' --tests '*.StepProgramTest' --tests '*.OrderedProductTest' :relang-runner:test --tests '*.WorkerTransferTest' --tests '*.RunnerSessionTest' :relang-runner:installDist :relang-lsp:test :relang-intellij:test testVSCodeHost`
  passed in 1m57s with 82 core, 56 runner, 59 LSP and 28 IntelliJ tests.
  Both unpacked and installed VS Code hosts passed. This run preceded the
  additional regression cases below.
- All three new JVM CLI cases passed, including RL2030 at 5:17, nested
  Float data at a named entry and a saved pair referencing one timer.
  `sh relang-python/check.sh unit` passed 49 tests.
- A Java-only compilation of the external host and tests caught a local
  name collision in CheckReference. After the rename and qualification of
  orders.Batch, javac, RunnerFixtures and CheckGraph passed. A three-module
  JVM probe rejected 42 at the second price and restored 42.0 with its tag.
  These checks did not execute any native library.
- Internal review led to regression cases for a narrowed return after
  `is`, local alias preservation, missing LSP fixture tracking, closures
  and hidden values in failure metadata. The intermediate StepProgramTest,
  StepWireTest, StepClosedTest, OrderedProductTest, ReLangStateValueTest,
  TransferRulesTest and WorkerTransferTest run reproduced acceptance of a
  handle nested in Failure. Both worker codecs now reject malformed nested
  input and preserve the original receipt position for a valid retry.

## 2026-12-30 · Fast gate

The first verifyFast passed before the additional dynamic-local checks.
A second run compiled main before two metadata fixes and reproduced both
regressions. A dynamic local holding failure metadata must survive a
same-named user declaration. Standalone built-in members with the exact
schema can also pass through dynamic dispatch without a guest declaration.
Independent review confirmed the fixes. A declared external type takes
precedence when names overlap.

`./gradlew --continue verifyFast` passed on the integrated tree in 7m49s,
24 tasks executed and 22 up to date. All 2,078 core and 568 runner tests
passed without skips. All 231 JVM cases, 13 adapter checks and 49 Python
unit tests passed. The digest over 1,044 inputs outside development and
specs was identical before and after the run,
`6d27923c109f3ad1887084df740cdff8af61211045eda6e5a770676480e8f258`.
Full verification follows review. The combined native run, including
the external consumer and installed wheel, is pending.
