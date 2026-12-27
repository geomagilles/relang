# 022 — Structural and mixed numeric equality

- [ ] Start from [FloatPrimitiveTest](../../../relang-core/src/test/java/com/relang/primitives/FloatPrimitiveTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Apply one comparability rule before lowering, compare fields after restoration and distinguish a mixed comparison from comparing two active alternatives of a union.
- [ ] Retain the optional-vs-none guards from 019. Exercise equality on a union with two different active alternatives and on recursively comparable products after the nesting migration.
- [ ] Run `./gradlew :relang-core:test --tests '*.FloatPrimitiveTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
