# 023 — Strict and optional numeric casts

- [ ] Start from [FloatPrimitiveTest](../../../relang-core/src/test/java/com/relang/primitives/FloatPrimitiveTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Check finite integral bounds before narrowing. Test optional input, unary and cast precedence, repeated casts and single evaluation of a suspending operand.
- [ ] Preserve the exact Int, original Float and a completed rounded conversion together across a fresh-process restore. Test the half-open bounds −2⁶³ inclusive and 2⁶³ exclusive. Verify no wire change for existing numeric tags and gate code changes by exact build.
- [ ] Run `./gradlew :relang-core:test --tests '*.FloatPrimitiveTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
