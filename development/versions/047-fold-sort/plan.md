# 047 — Reduce and stable sorting

- [x] Demonstrate a sum with `reduce(initial)` and safe first and last reads on empty and populated lists. Record whether `sumOf` or `groupBy` merits separate specification work. Neither is required for 047.
- [x] Start from [ExecutionSemanticsTest](../../../relang-core/src/test/java/com/relang/bytecode/ExecutionSemanticsTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [x] Restore the accumulator or cached key prefix before continuing. Test nested early return and panic while evaluating a key, with no later invocation or mutation of the input.
- [x] Test the serial-request warning in reduce and sortedBy, including a fresh request hidden inside a helper. Observe pre-existing handles as a negative control and confirm sorting never reruns a key.
- [x] Run `./gradlew :relang-core:test --tests '*.ExecutionSemanticsTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).

## Delivery checks

- [x] Check homogeneous Int, Float and String keys, exact integer order, tied signed zeros, NaNs last and Unicode scalar order. Reject optional, mixed and unsupported keys. Cover empty, absent and singleton receivers.
- [x] Verify the S5 and S8 cases with one event per transition and worker restart. Preserve accumulator, key prefix, order of writes and operation IDs. Validate malformed progress.
- [x] Check CLI, LSP, TextMate, VS Code and IntelliJ. Exercise the [Lists guide](../../../relang-docs/topics/reference-lists.md), its runnable examples, navigation and Writerside.
- [ ] Run native qualification only at [049](verification.md#native-qualification).
