# 047 — Reduce and stable sorting

- [ ] Demonstrate a sum with `reduce(initial)` and safe first and last reads on empty and populated lists. Record whether `sumOf` or `groupBy` merits separate specification work. Neither is required for 047.
- [ ] Start from [ExecutionSemanticsTest](../../../relang-core/src/test/java/com/relang/bytecode/ExecutionSemanticsTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Restore the accumulator or cached key prefix before continuing. Test nested early return and panic while evaluating a key, with no later invocation or mutation of the input.
- [ ] Test the serial-request warning in reduce and sortedBy, including a fresh request hidden inside a helper. Observe pre-existing handles as a negative control and confirm sorting never reruns a key.
- [ ] Run `./gradlew :relang-core:test --tests '*.ExecutionSemanticsTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
