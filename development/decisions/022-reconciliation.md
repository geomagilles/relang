# 022 — Reconcile uncertain attempts

**Accepted 2026-12-31 after independent review and JVM verification for [038](../versions/038-reconciliation/README.md)** at
`2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8` under the
[snapshot policy](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md),
[matching-build policy](004-matching-build.md) and [RFC 007](007-arbitrary-integer-snapshots.md).

## Authorization and evidence

Before calling an adapter commit an attempt under the current fenced
revision, execution, operation ID and captured binding. The trusted adapter
verifies the provider's evidence against that identity, key, payload, scope
and attempt. The runtime validates correlation and the typed value. Missing
adapters and absent records leave the attempt unknown. Conversion failure
cannot authorize a retry. Require identical evidence for redelivery.
Reject conflicting or re-signed verdicts and stale attempts. Preserve
results independently of acknowledgement. Never send again to repeat an ack.

Only one attempt may be unknown per operation. Require proof of no effect
and a fence against future application including delayed sends. Each earlier
attempt must already be invalidated. No provider deduplication or permission
to repeat is assumed. The saved budget and deadline still apply. Resolve
effective cancellation first, then expiry, then verified exhaustion, or
release safely for dispatch. A late result after closure only updates the
surviving ledger. Keep an oversized valid result queued for migration
without reissuing the action.

## Formats and recovery

Managed recovery uses the existing attempt records and pinned binding.
A retained deadline identifies the unknown attempt at its ledger prefix
so replay skips the excluded timeout even after a later verified receipt.
NoEffect field 3 identifies an earlier terminal reservation committed
before owner cancellation. The host verifies ordering against its journal.
The reference journal adds attempts at field 20 with operation and attempt
IDs, start time, optional fence time and evidence. Derive outcome from evidence, publication
and consumed verdict. QueuedReply adds no_effect at 13, attempt_id at 14
and receipt at 15. StepState field 16 marks a resolved wait whose caller
is parked for reconciliation. Clear it on guest entry or closure. Preserve the journal and prior state together until
the atomic commit. Recover SENDING as unknown after takeover.

Project the locked set of unknown operations as sorted unique pending IDs
in Control field 8. This host projection is required on every affected raw
step, including a verdict on one of those IDs. A deadline tick cannot resolve
an uncertain operation. Record timer winners and other resolutions in
order while the continuation stays parked. Resume only once the final ID
clears and the saved wait is ready. Keep a ready caller ahead of new signal
matching and slot refills. A closed owner cannot reenter.

The additive fields preserve the frame ABI. Older hosts could ignore
uncertainty. Upgrade runtime, adapter, generated bindings and journal
together. Refuse mismatched versions in both directions. Roll back with
the matching store and binary without losing outstanding provider evidence.
See [verification](../versions/038-reconciliation/verification.md) for
restart, refusal and race tests. Canonical contract edits remain separate.

## Verification

StepProgramTest.checksCompilerIdentityBeforeLoadingInstructions rejects
both previous and future format tags and mismatched builds.
EngineReplayTest.timerCheckpointRequiresMatchingVersionInBothDirections
exercises the matching-binding gate in each direction. DurableWorkerTest
refuses mismatched imported builds before sending. These are refusal tests
under the matching-build policy. ReconciliationTest and CheckReference
cover attempt loss and restart. See the [dated evidence](../versions/038-reconciliation/verification.md).
