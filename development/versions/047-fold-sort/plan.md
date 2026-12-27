# 047 — Reduce and stable sorting

- [ ] Start from [ExecutionSemanticsTest](../../../relang-core/src/test/java/com/relang/bytecode/ExecutionSemanticsTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Restore the accumulator or cached key prefix before continuing. Test nested early return and panic while evaluating a key, with no later invocation or mutation of the input.
- [ ] Run `./gradlew :relang-core:test --tests '*.ExecutionSemanticsTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
