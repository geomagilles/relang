# 020 — Pin linked payment actions and validate family outcomes

**Accepted 2026-12-31 after independent review, [PR 114 review](https://github.com/geomagilles/relang/pull/114#pullrequestreview-6577992013)
and [JVM verification](../versions/037-action-bindings/verification.md).**

Applies to [037](../versions/037-action-bindings/README.md) at
`3195b864788809ef6384afd13fcf26a0c424f2ac`, with current declaration
syntax and the 067 positional rule. Applies to the [snapshot policy](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md)
and [matching-build recovery](004-matching-build.md).

## Invariants

A linked module declares the payment adapter functions and records. Its
exact source travels in the compiled closure. Pin that identity and the
runtime binding version before dispatch. Reserve payments.charge and
payments.transfer for the linked built-in. Check the argument against the
declared nominal record and check Receipt or Declined on delivery. In
ActionFailed the payments family permits only ProviderUnavailable and
InvalidRequest with one String reason. Check the name, family, origin
and payload before settlement and after restoration.

Managed requests keep the existing operation encoding for argument,
absolute deadline, duration, attempt budget and history. The managed
adapter has zero delay and requires fenced no-effect evidence before
another attempt. A caller deadline can shorten the deployment limit.
An invalid caller duration settles locally. A deployment error discards
the tentative transition and keeps the original event for retry.
Managed inbox Ledger gains optional string invalid_policy_action at 5,
only for a pending event and known operation. Clear it on consumption
or supersession. No payment arguments enter the diagnostic.

For step hosts, ActionTimeout accepts optional int32 max_attempts at 3
and optional int64 delay_millis at 4. Dispatch stores binding_version
(string 8), max_attempts (optional int32 9) and delay_millis (optional
int64 10) for typed actions. The immutable module ID covers the signature.
The external host owns physical delivery and must respect those limits.
Validate policy on creation and preserve captured fields on subsequent
events even if deployment settings change.

## Compatibility and rollout

Deploy matching compiler, engine, journal and deterministic provider
together. Reject mismatched builds, changed signatures, missing mandatory
fields, unknown versions and inconsistent payloads before any send.
Keep the original binaries, module and complete store together to roll
back. Never reinterpret an in-flight payment with another adapter.
No cross-build migration. Test current round trips, incompatible versions
in both directions, forged replies, crash after admission, restart before
delivery and duplicate receipts. Require passing evidence and review
before merge. Canonical contract updates remain maintainer work.

## Host projections

Both host manifests identify the family as payments, binding as
`payments-v1/<action>` and result contract as `payments-v1/ChargeResult`.
The reference store uses local publication for caller errors. A positive
delay expands to one entry per retry and requires 2 to 1024 attempts.
A zero delay requires no array and accepts any positive int32 budget.
The default policy is one attempt, 60 seconds and zero delay. Repetition
requires proof of no effect and fencing. No live payment gateway is enabled.

On exhaustion, cancellation and enforced deadlines take precedence.
Otherwise retain uncertainty until the host supplies complete verified
family evidence under [RFC 007](007-arbitrary-integer-snapshots.md).
Managed Confirmed carries the error and receipt together. A bare final
Invalidated cannot substitute for them. The step host supplies that
ActionFailed in NoEffect with the original ID and decision timestamp.

### Why the last attempt requires a complete verdict

[§9.2](https://github.com/geomagilles/relang/blob/34a4e6ba79ef26ebf0c10d4b02c6ab68f8d92b2a/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation)
requires committing a terminal family failure once every attempt is
proved ineffective and no further attempt is possible. RFC 007 requires
the binding's verified error fields in that same decision. The managed
host must therefore assemble the fence and family error before submitting
the final verdict. A bare fence proves that the operation had no effect.
It supplies neither the error variant nor its reason. Treating the proof
identifier as the reason would expose opaque evidence to the program.

The managed API has a narrower input contract here. It rejects a bare
final fence before admission, so the owner can still show OutcomeUnknown
while the provider already knows there was no effect. The host supplies
the proof as the receipt and the verified failure as the value in one
Confirmed event for that attempt. Committing it clears uncertainty and
settles the family failure atomically. No retry or automatic fallback
is allowed during the gap. This binding requires a deterministic provider
that can supply both pieces of evidence.

PaymentWorkerTest.exhaustedPaymentWaitsForVerifiedErrorEvidence covers
rejection, restart, confirmation and redelivery. StepActionBindingTest
checks the corresponding no-effect verdict, missing and foreign binding
versions and changed signatures. PaymentWorkerTest also exercises both
checkpoint encodings across repair, independent waits and process death.
