# 051 — Select against an evolving snapshot

- [ ] Start from [DurableWorkerTest](../../../relang-runner/src/test/java/com/relang/nodes/DurableWorkerTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Activate on first dependent wait or unrelated suspension. On each event revisit every unaccepted candidate, including failures and cancellations. Persist pass order, immutable captures and final decisions.
- [ ] Supply the predicate half of decision example 25. Permit a local accumulator updated by a nested map inside the predicate. Reject reading or writing an enclosing var. A captured immutable copy must retain its value after restart.
- [ ] At activation evaluate all distinct unaccepted candidates even after reaching the requested count. For `[a, b].earliest(1) { it == a or (1 / zero > 0) }` supply zero = 0. Construction is inert. Activating the wait panics on b. Count zero calls no predicate. Repeat with duplicate a, then restart a separate still-open selection after one acceptance and prove only the remaining candidates are revisited.
- [ ] Restart the decided join before a returns. Fail a and require `([failureA] & valueB)` without AndFailed, changed identities or another selection pass. Contrast a failed b, which fails the join itself.
- [ ] Run `./gradlew :relang-runner:test --tests '*.DurableWorkerTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
