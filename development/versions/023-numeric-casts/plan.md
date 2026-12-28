# 023 — Strict and optional numeric casts

- [ ] Start from [FloatPrimitiveTest](../../../relang-core/src/test/java/com/relang/primitives/FloatPrimitiveTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Check finiteness and integrality without narrowing through a machine integer. Test optional input, unary and cast precedence, repeated casts and single evaluation of a suspending operand.
- [ ] Preserve the exact Int, original Float and a completed rounded conversion together across a fresh-process restore. Test both sides of ±2⁶³, the largest finite binary64 value, ties around 2⁵³ and both signs of 2¹⁰²⁴. Reuse the versioned integer format from 013. Check a magnitude breach under `as? Int` produces a host diagnostic.
- [ ] Run `./gradlew :relang-core:test --tests '*.FloatPrimitiveTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
