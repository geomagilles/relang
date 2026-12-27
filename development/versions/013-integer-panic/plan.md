# 013 — Checked integers and terminal panic

- [ ] Start from [IntPrimitiveTest](../../../relang-core/src/test/java/com/relang/primitives/IntPrimitiveTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Replace wrapping and leaked host exceptions with checked operations and a located panic record. Crash during terminal commit, retain one panic ID, stop later work and request cancellation.
- [ ] Run `./gradlew :relang-core:test --tests '*.IntPrimitiveTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
