# 032 — Separate direct selection from collection

- [ ] Start from [StepProgramTest](../../../relang-core/src/test/java/com/relang/bytecode/StepProgramTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Evaluate a prefix operand once, pass through failed acquisition and none, and restore an intermediate selection. Reject obsolete try prefixes while keeping `try(x)` valid.
- [ ] Run `./gradlew :relang-core:test --tests '*.StepProgramTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
