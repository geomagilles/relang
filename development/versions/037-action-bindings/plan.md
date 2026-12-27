# 037 — Typed actions and captured delivery policy

- [ ] Start from [StepProgramTest](../../../relang-core/src/test/java/com/relang/bytecode/StepProgramTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Link typed signatures. Capture argument values, binding version, policy, budget and deadline at creation. Show family, operation, total attempts, delays, history and retry conditions.
- [ ] Run `./gradlew :relang-core:test --tests '*.StepProgramTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
