# 023 — Strict and optional numeric casts

- [ ] Start from [FloatPrimitiveTest](../../../relang-core/src/test/java/com/relang/primitives/FloatPrimitiveTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Check finite integral bounds before narrowing. Test optional input, unary and cast precedence, repeated casts and single evaluation of a suspending operand.
- [ ] Run `./gradlew :relang-core:test --tests '*.FloatPrimitiveTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
