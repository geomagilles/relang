# 011 — Commit one event and its whole command batch

- [ ] Start from [GoldenRecoveryTest](../../../relang-core/src/test/java/com/relang/nodes/GoldenRecoveryTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Align DurableWorker and StepProgram with the ReferenceRunner outbox. Compare event order, typed slots, aliases, ordinals and effects after every injected restart.
- [ ] Run `./gradlew :relang-core:test --tests '*.GoldenRecoveryTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
