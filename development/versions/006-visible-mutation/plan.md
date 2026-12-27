# 006 — Immutable let and mutable var

- [ ] Start from [VariableReassignmentTest](../../../relang-core/src/test/java/com/relang/variables/VariableReassignmentTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Track declarations and writes by resolved binding, lower mutable slots, test mutation across a checkpoint and offer only a proven declaration edit.
- [ ] Assert a never-written var produces a warning and a successful result. Reassigning under a nested conditional silences it. Keep immutable parameter errors distinct and repeat with immediate traversal captures in 045.
- [ ] Run `./gradlew :relang-core:test --tests '*.VariableReassignmentTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
