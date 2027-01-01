# 038 — Reconcile uncertain external outcomes

- [x] Verify both 038 scenarios in the [RFC 007 acceptance gate](../../decisions/007-arbitrary-integer-snapshots.md#evidence-and-acceptance-gate), including deadline replay at the recorded ledger position and closure with a reserved success.
- [x] Start from [GoldenRecoveryTest](../../../relang-runner/src/test/java/com/relang/nodes/GoldenRecoveryTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [x] Reconcile the pre-send records from 037. Prove nonapplication and fence delayed sends, or require explicit repeat permission or provider deduplication over operation, key, payload, scope and full window.
- [x] Clear an ID only on a verified result or a safe return to dispatch under the saved budget. When nonapplication and fencing are proven but another attempt is barred, test effective cancellation, expired deadline and exhausted policy as distinct terminal results.
- [x] Use the managed receive queue from 011 with a winning timer. Deliver a signal on another channel during reconciliation. Keep it buffered across restart and let the resumed caller withdraw first.
- [x] Reconcile one ID and keep code paused. Fence the other after its budget expires, then verify the terminal family failure before allowing the saved winner to proceed. Contrast a lost acknowledgement **after** committing a result. Re-acknowledge with zero additional sends.
- [x] Count attempts, actual provider effects and observations separately. Include a delayed delivery after takeover and explicit invalidation of prior attempts. Repeat with an uncertain notification after successful closure.
- [x] Re-run the [028 bound-handler crash scenario](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/design-decisions.md#L4290) (decision row 46) with an uncertain primary. Its fallback must issue no command until a verified failure becomes available.
- [x] Run `./gradlew :relang-runner:test --tests '*.GoldenRecoveryTest'` and the new focused tests.
- [x] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).

## Questions deferred from 013

[The RFC 007 amendment](../../decisions/007-arbitrary-integer-snapshots.md#scope-of-013)
preserves uncertain outcomes. Resolve these questions here before extending
the delivery protocol. Review any persisted changes under the snapshot policy.

- [x] Define how the host verifies and persists provider receipts and adapter identity. Distinguish invalid conversion from unknown delivery. Test missing adapters, invalid duplicates anywhere in the queue and closure before conversion.
- [x] Decide when redeliveries and results from different attempts conflict. Compare re-signed results, authorized repeats and deduplicated attempts. Preserve committed outcomes and unrelated surviving work.
- [x] Specify how to handle late success and failure from a fenced attempt while a newer attempt is running. An old failure must never settle the newer attempt.
- [x] Define the evidence an authoritative verdict must cover, including repeated receipts and proof that no attempt took effect. Test incomplete evidence, restart, duplicate verdicts and reconciliation after closure.
- [x] Apply §9.3 to oversized verdicts. Test durable retention, visible diagnostics, independent blockers, migration and exactly-once resolution without dispatching again.

## Later checks

- [x] Repeat the ready-caller scenario with durable signal ingress at [041](../041-approval-signals/verification.md).
- [ ] Repeat with slot refill when dispatch groups arrive in 048.
- [x] Run [native qualification](verification.md#native-qualification) with 044.
