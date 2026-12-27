# 049 — Combine limits across shared graphs

- [ ] Start from [GoldenRecoveryTest](../../../relang-core/src/test/java/com/relang/nodes/GoldenRecoveryTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Traverse reachable actions, skip blocked ordinals and reserve every group atomically. Rebuild all memberships before admission. Delay refill for a ready but reconciliation-blocked caller.
- [ ] Run `./gradlew :relang-core:test --tests '*.GoldenRecoveryTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
