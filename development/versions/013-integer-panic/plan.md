# 013 — Checked integers and terminal panic

- [ ] Start from [IntPrimitiveTest](../../../relang-core/src/test/java/com/relang/primitives/IntPrimitiveTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Replace wrapping and leaked host exceptions with checked operations and a located panic record. Crash during terminal commit, retain one panic ID, stop later work and request cancellation.
- [ ] Crash before and after the panic commit with queued work. Verify the owner cannot publish unsent intents on recovery. Already uncertain sends retain evidence without reopening the owner.
- [ ] Replace mixed cases in FloatPrimitiveTest and [primitives/numeric](../../../conformance/primitives/numeric/program.re) with same-type operands plus negative controls for every operator. Migrate `5.0 / 2` to `5.0 / 2.0`. Cast an Int operand before division for a fractional result. Verify no effects on a static mismatch.
- [ ] Run `./gradlew :relang-core:test --tests '*.IntPrimitiveTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
