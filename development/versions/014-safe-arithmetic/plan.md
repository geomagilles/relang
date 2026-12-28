# 014 — Parse integers and guard individual operators

- [ ] Start from [ExecutionSemanticsTest](../../../relang-core/src/test/java/com/relang/bytecode/ExecutionSemanticsTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Mirror the strict boundary cases from 013 with `+?`, binary and unary `-?`, `*?` and `/?`. Check timestamp difference yields `Duration?` and timestamp plus duration yields `Timestamp?`. Suspend the right operand after an absent left operand and verify single evaluation after recovery.
- [ ] Test both signs beyond 64 bits, leading zeros against input byte limits and safe arithmetic crossing the magnitude budget. Distinguish host diagnostics from absence.
- [ ] Type optional operands and lower one guard per operator. Preserve evaluated operands across restart. Pin precedence, new-line unary minus and Float infinity tests.
- [ ] Run `./gradlew :relang-core:test --tests '*.ExecutionSemanticsTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
