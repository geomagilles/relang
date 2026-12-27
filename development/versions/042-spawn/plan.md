# 042 — Spawn an isolated named child

- [ ] Start from [DurableContinuationTest](../../../relang-core/src/test/java/com/relang/bytecode/DurableContinuationTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Commit creation intent with evaluated arguments. Fault around creation and completion delivery. Prove inline failure identity differs from wrapping at the child boundary.
- [ ] Crash at successful parent closure before a committed child is created. Recover by parent and ordinal, preserve budgets and permit only the original child. Test cancellation on each side of the creation fence.
- [ ] Have a child return an ActionCanceled failure directly, propagate it and return it nested in a list. Expect two FunctionFailed wrappers and one successful list. Contrast effective child cancellation and a child panic.
- [ ] Run `./gradlew :relang-core:test --tests '*.DurableContinuationTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
