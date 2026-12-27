# 038 — Reconcile uncertain external outcomes

- [ ] Start from [GoldenRecoveryTest](../../../relang-core/src/test/java/com/relang/nodes/GoldenRecoveryTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Reconcile the pre-send records from 037. Prove nonapplication and fence delayed sends, or require explicit repeat permission or provider deduplication over operation, key, payload, scope and full window.
- [ ] Clear an ID only on a verified result or a safe return to dispatch under the saved budget. When nonapplication and fencing are proven but another attempt is barred, test effective cancellation, expired deadline and exhausted policy as distinct terminal results.
- [ ] Use the managed receive queue from 011 with a winning timer. Deliver a signal on another channel during reconciliation. Keep it buffered across restart and let the resumed caller withdraw first. Repeat with durable ingress at 041 and slot refill at 048.
- [ ] Reconcile one ID and keep code paused. Fence the other after its budget expires, then verify the terminal family failure before allowing the saved winner to proceed. Contrast a lost acknowledgement **after** committing a result. Re-acknowledge with zero additional sends.
- [ ] Count attempts, actual provider effects and observations separately. Include a delayed delivery after takeover and explicit invalidation of prior attempts. Repeat with an uncertain notification after successful closure.
- [ ] Re-run the [028 bound-handler crash scenario](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/design-decisions.md#L4290) (decision row 46) with an uncertain primary. Its fallback must issue no command until a verified failure becomes available.
- [ ] Run `./gradlew :relang-core:test --tests '*.GoldenRecoveryTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
