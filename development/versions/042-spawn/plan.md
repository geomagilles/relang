# 042 — Spawn an isolated named child

- [ ] Start from [DurableContinuationTest](../../../relang-core/src/test/java/com/relang/bytecode/DurableContinuationTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Commit creation intent with evaluated arguments. Fault around creation and completion delivery. Prove inline failure identity differs from wrapping at the child boundary.
- [ ] Run `./gradlew :relang-core:test --tests '*.DurableContinuationTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
