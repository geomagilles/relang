# 053 — Correct shared graphs and late successes

- [ ] Start from [GoldenRecoveryTest](../../../relang-core/src/test/java/com/relang/nodes/GoldenRecoveryTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Save targets, source order, edges and correction IDs. Exercise parallel handlers, explicit sequencing and named child corrections through restart.
- [ ] Permit composite targets only where distinct registrations cannot overlap. Until 056, use a conservative pre-effect check to reject unproven combinations, including aliases and helpers. Preserve multiple consumers of a single registered leaf. Exercise a failed join containing a successful registered member. Distinguish full compensation from cancellation.
- [ ] On a pending registered target, durably request cancellation with reason compensation, process a late success immediately and skip effective cancellations. Reconcile under the same ID. Leave multi-correction lists and per-handler batch limits to 055.
- [ ] Run `./gradlew :relang-core:test --tests '*.GoldenRecoveryTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
