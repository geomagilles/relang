# 051 — Select against an evolving snapshot

- [ ] Start from [DurableWorkerTest](../../../relang-core/src/test/java/com/relang/nodes/DurableWorkerTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Activate on first dependent wait or unrelated suspension. On each event revisit every unaccepted candidate, including failures and cancellations. Persist pass order, immutable captures and final decisions.
- [ ] Supply the predicate half of decision example 25. Permit a local accumulator updated by a nested map inside the predicate. Reject reading or writing an enclosing var. A captured immutable copy must retain its value after restart.
- [ ] Run `./gradlew :relang-core:test --tests '*.DurableWorkerTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
