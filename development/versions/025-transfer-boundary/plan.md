# 025 — Recursive transfer checks

- [ ] Start from [StepProgramTest](../../../relang-core/src/test/java/com/relang/bytecode/StepProgramTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Share recursive checks across signatures, actual host inputs and state restoration. Exercise worker codecs and the external native consumer with malformed data.
- [ ] Recheck 005 with a wrong numeric alternative in a nested external payload. Verify the original typed data survives both codecs. Reject a mismatch before accepting input or invoking a handler.
- [ ] Reject an inactive handle-bearing member of a sealed group even though the group itself has no fields. Recheck before accepting host input or transferring a result.
- [ ] Run `./gradlew :relang-core:test --tests '*.StepProgramTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).

## Batch native qualification

- [ ] Once 025 has cleared review and is otherwise ready to merge, run
  `./gradlew --continue --parallel --max-workers=4 :relang-native:runnerTest verifyNative`
  for the combined 017–025 candidate. Inspect conformanceNative, compiledProgramTest,
  nativeCompilerTest, CheckReference via runnerTest, managedRunnerTest and pythonNativeTest.
  Record results by host in [025 verification](verification.md) and update
  [compliance](../../COMPLIANCE.md) only for boundaries exercised.
- [ ] For [017](../017-sealed-variants/verification.md), check types/sealed-variants,
  durability/sealed-variants and modules/sealed-variants against the JVM results.
  Verify both constructors, the concrete tag after suspension, the imported alias
  and the installed Python runner's result after reopen.

- [ ] For 018, check control/typed-match, durability/typed-match, durability/product-pattern, modules/typed-match
  and the match diagnostics across native and JVM launchers. Compare two waits
  and the selected arm in CheckReference and compiledProgramTest. Confirm that
  RunnerFixtures and the Python parked timer still provoke a recoverable guest error.

- [ ] For 019, check types/optional-navigation, durability/optional-navigation,
  modules/optional-navigation and static errors on both CLIs. Compare list-free
  optional navigation and waits in CheckReference, compiledProgramTest and
  the installed Python runner after reopen.

- [ ] For 020, compare collections/list-access and durability/list-access,
  diagnostics, the compiled standalone and shared step results. Exercise
  LIST_BOUNDS with the installed Python module and runner across reopen.

- [ ] For 021, qualify ABI 3 and RLS3 on step and managed clients. Compare
  collections/map-access, collections/json-object and durability/map-access
  across the JVM, native interpreter, standalone and shared runtime. Reopen
  the Python runner after updating an integer-key map with stored absence.

- [ ] For 022, compare structural equality, exact JSON numbers, explicit
  numeric conversions and mixed-operand diagnostics on the JVM and native CLI. Run types/equality
  and durability/equality through CheckReference, the standalone compiler
  example and the compiled restart case.

- [ ] For 024, compare typed JSON decoding and recovery on the native CLI,
  compiled programs, CheckReference and the installed SDK. Reopen a panic
  after a suspended strict cast. Check its path, expected type and observed kind.
