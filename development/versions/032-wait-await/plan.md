# 032 — Separate direct selection from collection

- [ ] Start from [StepProgramTest](../../../relang-core/src/test/java/com/relang/bytecode/StepProgramTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Evaluate a prefix operand once, pass through failed acquisition and none, and restore an intermediate selection. Reject obsolete try prefixes while keeping `try(x)` valid.
- [ ] Rename the old local `wait` in ExecutionSemanticsTest before reserving the word. Check right-nested prefixes, same-line `try wait`, valid `try(x)` and the equivalent return on failed acquisition.
- [ ] Run `./gradlew :relang-core:test --tests '*.StepProgramTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
