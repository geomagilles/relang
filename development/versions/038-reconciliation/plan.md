# 038 — Reconcile uncertain external outcomes

- [ ] Start from [GoldenRecoveryTest](../../../relang-core/src/test/java/com/relang/nodes/GoldenRecoveryTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Persist attempt intent before sending. Prove nonapplication and fence delayed sends, or require explicit repeat permission or provider deduplication over operation, key, payload, scope and full window.
- [ ] Run `./gradlew :relang-core:test --tests '*.GoldenRecoveryTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
