# 013 — Exact integers and terminal panic

After [065](../065-python-sdk/README.md), check all allocations against the [063 format inventory](../063-runner-module/README.md), the [064 native interface](../064-native-runner/README.md) and [RFC 008](../../decisions/008-unified-execution.md). Apply resource checks and panic closure in the shared engine. Verify that the runner retains blocked inputs and fences publication on terminal panic.

- [ ] Review storage for the specific Blocked diagnostic before implementing budget enforcement. The 061 codecs retain the generic blocker only. Verify diagnostic recovery for both initial and later breaches.
- [ ] Start from [IntPrimitiveTest](../../../relang-core/src/test/java/com/relang/primitives/IntPrimitiveTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Reject oversized start and signal arguments before admission with the failing field path. Create no root on a failed start. A rejected signal leaves execution state unchanged and its ID available for valid retry. Exercise the admission check here and the durable ingress in 041.
- [x] Obtain maintainer approval for [RFC 007](../../decisions/007-arbitrary-integer-snapshots.md) before changing persistence.
- [x] Obtain maintainer approval for the [RFC 007 amendment](../../decisions/007-arbitrary-integer-snapshots.md#recovery-amendment-for-013) reconciling decisions 003–006.
- [ ] Verify fresh identifiers, correction eligibility and clock, engine enforcement of blockers, migration and cancellation at S. Attach passing compatibility and crash recovery evidence to the implementation PR.
- [ ] Preserve pending inputs, operation IDs and existing blockers across restart. Regression-test worker confirm, invalidate and stale attempt refusal in both codecs, including at the snapshot limit. Leave [advanced provider reconciliation](../038-reconciliation/plan.md#questions-deferred-from-013) to 038.
- [ ] Round-trip all supported primitive values and absence under the baseline schema. Reject unsupported encodings and preserve the pinned profile.
- [ ] Test both endpoints and one millisecond beyond for addition and subtraction. Subtract opposite timestamp endpoints, negate the minimum duration and divide it by −1. Check truncation toward zero for negative division. With n = 2⁶⁴, verify zero duration times n and 1ms divided by n yield zero, while 1ms times n panics. Preserve endpoint values across restart and reject invalid stored times.
- [ ] Replace wrapping with exact integer operations. Remove the special minimum literal case and retain Duration literal diagnostics. Exercise large values in signals, host results and nested state.
- [ ] Enforce input, magnitude and snapshot budgets including folded and skipped expressions. Test interrupted migration, incompatible readers in both directions and recovery with a different worker default. Resume a suspended 2⁶⁴ − 1 plus one in a fresh process with sufficient and insufficient budgets. Verify exact results or host refusal without duplicate dispatch.
- [ ] Obtain [RFC 010](../../decisions/010-panic-record.md) approval for the persisted panic ID, terminal step position and recovery rules before implementing panic persistence. Coordinate format tags with RFC 007.
- [ ] Locate integer zero-divisor panics. Crash during terminal commit, retain one panic ID, stop later work and request cancellation.
- [ ] Crash before and after the panic commit with queued work. Verify the owner cannot publish unsent intents on recovery. Already uncertain sends retain evidence without reopening the owner.
- [ ] Replace mixed cases in FloatPrimitiveTest and [primitives/numeric](../../../conformance/primitives/numeric/program.re) with same-type operands plus negative controls for every operator. Migrate `5.0 / 2` to `5.0 / 2.0`. Cast an Int operand before division for a fractional result. Verify no effects on a static mismatch.
- [ ] Run `./gradlew :relang-core:test --tests '*.IntPrimitiveTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
