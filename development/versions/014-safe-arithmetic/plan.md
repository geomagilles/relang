# 014 — Parse integers and guard individual operators

- [ ] Start from [ExecutionSemanticsTest](../../../relang-core/src/test/java/com/relang/bytecode/ExecutionSemanticsTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Type optional operands and lower one guard per operator. Preserve evaluated operands across restart. Pin precedence, new-line unary minus and Float infinity tests.
- [ ] Run `./gradlew :relang-core:test --tests '*.ExecutionSemanticsTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
