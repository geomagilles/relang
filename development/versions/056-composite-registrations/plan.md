# 056 — Coordinate overlapping registrations

**Open decision.** Blocked on the interaction of registrations on different related identities. Do not select precedence or assume both should execute. Record the accepted answer and recheck the pin before implementation.

- [ ] Start from [GoldenRecoveryTest](../../../relang-runner/src/test/java/com/relang/nodes/GoldenRecoveryTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Obtain the target rule for eligibility and ordering. Encode its exact handler set and trace before implementing, then verify idempotence through a fault between corrections.
- [ ] Run `./gradlew :relang-runner:test --tests '*.GoldenRecoveryTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
