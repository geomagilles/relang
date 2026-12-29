# 014 — Parse integers and guard individual operators

Use the decimal spelling of integer literals with an optional leading sign.
Count the entire UTF-8 input before accepting a single underscore between digits,
removing leading zeros or checking the magnitude. Reject spaces, exponents and
non-ASCII digits as invalid text. This is the implementation choice where §4.1
leaves valid integer text unspecified. No new saved fields or runtime tags.

- [x] Start from [ExecutionSemanticsTest](../../../relang-core/src/test/java/com/relang/bytecode/ExecutionSemanticsTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [x] Mirror the strict boundary cases from 013 with `+?`, binary and unary `-?`, `*?` and `/?`. Check timestamp difference yields `Duration?` and timestamp plus duration yields `Timestamp?`. Suspend the right operand after an absent left operand and verify single evaluation after recovery.
- [x] Test both signs beyond 64 bits, leading zeros against input byte limits and safe arithmetic crossing the magnitude budget. Distinguish host diagnostics from absence.
- [x] Type optional operands and lower one guard per operator. Preserve evaluated operands across restart. Pin precedence, new-line unary minus and Float infinity tests.
- [x] Run `./gradlew :relang-core:test --tests '*.ExecutionSemanticsTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
