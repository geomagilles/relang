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

## 2026-12-30 · Review of 59e725f

All three findings in [PR 87](https://github.com/geomagilles/relang/pull/87)
were confirmed. A dynamic handle now fails at the outgoing request with
a located RL3001. After reopen both codecs retain the verified receipt,
without the speculative command. One worker reuses the declaration index
across admission, execution and repeated loads. Missing types inside a
signal's record produce RL2009 alone unless a real handle is also present.

`./gradlew --continue :relang-core:test --tests '*.TransferRulesTest' --tests '*.StepProgramTest' :relang-runner:test --tests '*.WorkerTransferTest' --tests '*.RunnerSessionTest' --tests '*.DurableWorkerTest' :relang-lsp:test`
passed in 1m12s with 86 core, 177 runner and 59 LSP tests, no failures or skips.
`sh relang-python/check.sh unit` passed 49 tests. The new installed-wheel
receipt test awaits the batch qualification. The 1,044-input digest was
`6b0cd74da7e19cd8c1bd82eb94d9e1e3f6456b865859e4f7685810a25f50f8d3` before and after.
Independent reviewers confirmed the corrections. Full and native checks remain pending.

## 2026-12-30 · Full verification and initial native run

Claude and Codex cleared `0d83203bc26df3dea9a166168243f4c5af72d72f`.
The digest above matched before and after the checks on macOS arm64,
JDK 21, GraalVM Community 25.6.5.1 and Native Image 25.0.5.1.

- `./gradlew --continue verifyAll` passed in 9m33s with 35 tasks executed
  and 58 up to date. All 2,893 JUnit tests passed without skips, including
  2,079 core, 571 runner, 18 compiler, 59 LSP, 28 IntelliJ and 138 docs.
  All 231 JVM cases, 13 adapter checks, 49 Python unit tests, both VS Code
  hosts and the Writerside build passed despite an XDG_RUNTIME_DIR warning.
  Conditional Kotlin and searchable-options tasks were skipped.
- `./gradlew --continue --parallel --max-workers=4 :relang-native:runnerTest verifyNative`
  completed the interpreter, 231 native cases, standalone programs, compiler,
  external Java consumer, ABI and managed C checks. The aggregate failed in
  22m20s at pythonNativeTest. One of 95 tests still expected to transmit
  a timer as the argument of a managed request. The compiler correctly
  reported RL2030 on opening that program.
- Split the installed-only test into rejection before start and inspection
  of a local handle with a scalar action argument. `sh relang-python/check.sh installed`
  passed all 96 tests against the same wheel, with both examples returning
  705. The revised 1,044-input digest is `ba51a5d87d31668079742ff81f428bd6b16317122910b24c766e9dc1c30ad90e`.
  Only test_restart.py changed outside development. The unit branch in
  relang-python/check.sh selects other modules. All verifyAll inputs are
  unchanged. Repeat the native gate after review.

## 2026-12-30 · Combined 017–025 native qualification

Claude and Codex cleared `060a7eccb1a106e1948ed3175e459d44bb7afd5e`.
The only change outside development since the full pass is the installed-only
test above. The revised digest matched before and after the repeat.
On macOS arm64 with the same toolchain,
`./gradlew --continue --parallel --max-workers=4 :relang-native:runnerTest verifyNative`
passed in 10m13s. Gradle executed 9 tasks and reused 50. No failed or
skipped native tests. Both structure audits and 22 workflow tests passed.

| Host | Evidence |
| --- | --- |
| Native interpreter | The sorted list of 231 passing cases matched the JVM CLI exactly, including all three transfer-boundary cases. nativeInterpreterTest and nativeBytecodeTest reused 22 and 21 passing tests. |
| Standalone compiler | nativeCompilerTest rebuilt and ran programs with relangc, including negative diagnostics. compiledProgramTest reused 25 passing cases including separate processes for all 14 restart fixtures. |
| Shared library | CheckReference compared typed outcomes and waits. A nested Int in orders.Batch failed before creating the execution. A valid Float survived the wait. An invalid queued record left the journal unchanged and a valid retry completed after reopening. |
| Managed host | managedRunnerTest exercised ABI 3 and recovery with both queued orders returning 705. The external runner passed runtime selection, restart and journal checks. |
| Installed wheel | All 96 tests passed, including RLS3 step frames, fresh processes, interruption, a confirmed receipt followed by a guest error, and local handle inspection. Both examples returned 705. |

The tests cover 017 sealed tags and aliases, 018 match bindings and product
patterns, 019 lazy optional navigation, 020 list access and LIST_BOUNDS,
021 ordered maps with absence and JSON objects, 022 structural equality,
023 numeric casts, 024 exact decoding and the field path after a strict
mismatch, and 025 nested transfers. The tests retain the previous
checkpoint when input is rejected. Crash recovery and rejection of
unsupported module tags satisfy [RFC 013](../../decisions/013-transfer-contract.md).

Local artifacts include `relang-native/build/native/nativeCompile/relang`,
`relang-native/build/native/stepLibrary/librelang.dylib`,
`relang-compiler/build/native/nativeCompile/relangc` and
`relang-python/build/dist/relang-0.1.0.dev0-py3-none-macosx_26_0_arm64.whl`.
No release, other platform, migration or automatic hosted CI run.
Child transfers remain planned for 042. Canonical contract references
08 and 10 require separate maintainer updates.
