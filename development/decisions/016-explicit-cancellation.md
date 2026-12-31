# RFC 016 — Explicit cancellation across recovery

**2026-12-31 · Accepted after independent review, PR 105 review and JVM verification for [033](../versions/033-explicit-cancel/README.md)**

[§6.7 at 2f7998c](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#67-ownership-cancellation-and-observation)
requires a request to survive suspension and closure. A boolean alone
cannot identify which request took effect after a later owner close.
Inferring the reason from the current lifecycle loses that distinction.
Follow [policy 05](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md)
and retain the direct operands defined by [RFC 014](014-runtime-failures.md).

## Representation and invariants

Use worker snapshot 6 and compiled module tag
`ReLang-step/13/truffle-25.6.5.1`. Retain the cancellation flag.
Add string `cancellation_reason` at field 11 on AwaitableHandleProto
(JSON `cancellationReason`) and field 9 on StepOperation. Use the empty
string with no request. Preserve the first reason across repeats and
late outcomes. One transitional exception applies to a still-pending
sibling. An explicit call replaces its provisional sibling mark. A
settled outcome never changes. If a prior transition committed that
mark, retain its ledger entry and append the explicit request. An
explicit workflow request uses `requested`. Owner
closure uses `owner`. Keep the temporary automatic `sibling` producer
separate until 034 and 035. Parent and compensation producers belong
to later increments. A request never replaces a committed result.

Both JSON and protobuf retain the flag and reason in the authoritative
journal snapshot. The image used for checkpoint accounting excludes
host fences.

Step Control field 7, repeated string `withdrawable_operation_ids`,
is a transient host assertion. Under the locked journal revision, list
only pending, unsent operations with no competing attempt or accepted
outcome. Omission gives no such assurance. Operations created in the
current transaction have no prior send. Reject inconsistent control
input and never infer no effect from a missing response.

Record the first reason in the reference host cancellation ledger.
For same-step withdrawals retain a compact descriptor and digest with
LOCAL publication. Never dispatch a compacted command. With locked
proof, settle ActionCanceled inside the guest transaction without a
second event. Retain the fenced NoEffect route for prior requests.

Withdraw unsent work only with evidence that dispatch is impossible.
Preserve pending dispatch identities, attempts and uncertain outcomes.
A queued success can still settle the original handle. Local receive
and timer withdrawal prevents later delivery. A completed owner can
leave external work eligible. Failed, canceled and panicked owners
suppress fresh sends. Late evidence does not restart closed code.

## Compatibility and rollout

Reject older and newer snapshot versions and module tags. Preserve
matching-build identity checks. Test both directions of refusal, bad
reason and flag combinations, both codecs, crash before and after sends,
and restored workflows with an unrelated pending operation. Require
independent review, PR review and [passing evidence](../versions/033-explicit-cancel/verification.md)
before acceptance. Deploy runtime, compiler, host and bindings together.
Keep previous stores and binaries paired for outstanding executions
and rollback. Never relabel a checkpoint. Canonical updates to
[08](../../specs/v0.1/contracts/08-snapshot-v1.md) and
[10](../../specs/v0.1/contracts/10-runtime-compatibility.md) remain
separate maintainer work.

## 2026-12-31 JVM evidence

- [EngineReplayTest](../../relang-core/src/test/java/com/relang/nodes/EngineReplayTest.java)
  passed refusesMalformedProductArityAndUnsupportedWorkerFormats for
  versions 5 and 7 and rejectsMalformedCancellationEvidenceInBothCodecs
  for inconsistent flags, verdicts and reasons.
- [StepProgramTest](../../relang-core/src/test/java/com/relang/bytecode/StepProgramTest.java)
  passed checksCompilerIdentityBeforeLoadingInstructions for tags 12
  and 14, a changed identity and the matching build.
- [GoldenRecoveryTest](../../relang-runner/src/test/java/com/relang/nodes/GoldenRecoveryTest.java)
  passed crashesOnCompletedWithdrawalThenAfterSendingTheSurvivingNotification
  and queuedSuccessSurvivesCancellationWhenItsSendWasAlreadyInFlight
  across fresh JVMs in JSON and protobuf. The original ID survived,
  the canceled command stayed withdrawn and no late reply reopened code.
