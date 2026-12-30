# 022 — Structural equality and same-type numeric comparisons

- [x] Start from [FloatPrimitiveTest](../../../relang-core/src/test/java/com/relang/primitives/FloatPrimitiveTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [x] Compare raw JSON numbers by exact value before and after restart. Treat 1, 1.0 and 1e0 as equal and distinguish 1.00000000000000001.
- [x] Repeat across both operand orders. Verify adjacent large integer keys and values remain distinct across restart.
- [x] Apply one comparability rule before lowering, compare fields after restoration and distinguish a mixed comparison from comparing two active alternatives of a union.
- [x] Retain the optional-vs-none guards from 019. Exercise equality on a union with two different active alternatives and on recursively comparable products after the nesting migration.
- [x] With Int next = 9007199254740993 and Float cursor = 9007199254740992.0, reject `next > cursor`. Check `(next as Float) > cursor` is false and `next > (cursor as Int)` is true before and after restart. Never suggest one as an automatic replacement. Recheck literal patterns and migrated equality guards from 018.
- [x] Check ordering binds more tightly than equality. `true == 1 < 2` means `true == (1 < 2)` and returns true. Reject `(true == 1) < 2` with the correct location.
- [x] Run `./gradlew :relang-core:test --tests '*.FloatPrimitiveTest'` and the new focused tests.
- [x] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
