# RFC 014 — Runtime failures and composite operands

**2026-12-30 · Accepted by delegation for [026](../versions/026-runtime-failures/README.md)**

[Failure §§2–3 at 3195b86](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-failures-proposal.md#2-core-types)
requires an operation identity at each boundary. The runtime-owned declarations
on main at a700508 clarify validation on transfer and restore. A free message
and a source-less unwrap cannot establish an origin. Inferring one from the
nearest pending request would misattribute nested failures.

## Representation

Keep the existing JSON typedFailure and Protobuf failure envelopes. Refuse
message-only failures, ValueFailed and missing or extra variant fields.
Every variant has FailureMeta with nonempty id and sourceId, a timestamp
failedAt and an ExecutionRef with executionId and optional parentExecutionId
and functionName. Retain the same metadata on inline propagation. Compare
all fields for equality. Repeated identities must describe identical values.
Reject a reference to an ancestor. A failure at the root closes as Failed.
A container with that same failure closes as Completed.

For the current host and dispatch bindings, ActionFailed carries respectively
HostError or DispatchError with one string reason. Keep attempt history
outside these records. Check the execution, operation and binding against
the known request. Internal automatic sibling cancellation may still produce
the sibling reason until 034 and 035 retire those producers. Reject that
reason in new host input. The optional report is diagnostic only.

Record direct child IDs in order, preserving duplicates. Lower a contiguous
chain to one operation. A group or a bound intermediate owns its own ID.
AndFailed.cause is the decisive failure. A failed join records the
direct child ID in the existing operation winner slot. Check it against
the cause and the recorded resolution order. Give each failed handle a
distinct resolution order, including nested groups and cancellations in
the same transition. Reject duplicate failure orders on restore. This
preserves the first failure if a later join reuses its operands. A sibling
canceled by that same decision cannot become the trigger. Successful
branches of a shared event still tie and use source order. Only races
expose a winner to users. OrFailed.causes preserves one entry
per operand in source order. The decision retains those values even after
the remaining siblings settle. CompensationFailed carries an optional
original and a nonempty list of CompensationError records. Each entry
pairs the forward operationId with one distinct failing correction.
Multiple corrections may have the same forward target.

The new coordination instruction, unwrap location and changed binary
operator constants require ReLang-step/11/truffle-25.6.5.1. Reject other
module tags before evaluating code. Keep matching-build worker and step
state checks. The [RFC 010 amendment](010-panic-record.md#absent-optionals-in-026)
defines the local panic for typed absence.

## Rollout, rollback and evidence

Deploy compiler, runtime, runner and bindings together. Start fresh runs
on the new build. Retain original bytes and associated journals for existing
runs. Roll back with their original matching binaries and stores. Never
rewrite a tag or synthesize missing metadata.

Under [policy 05](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md),
require rejection of incompatible input and unknown tags, round trips
through both codecs, and crash recovery without duplicate dispatch.
Track FailureSchemaTest, CompositeFailureTest, StepProgramTest and
DurableWorkerTest in [026 evidence](../versions/026-runtime-failures/verification.md).
Independent and Claude reviews cleared the implementation. Recovery and
incompatible-state refusal passed on 22d47d4. Canonical updates to
[08](../../specs/v0.1/contracts/08-snapshot-v1.md) and
[10](../../specs/v0.1/contracts/10-runtime-compatibility.md) remain separate
maintainer work.

## Shared causes in JSON and Protobuf

Within a typed AndFailed or OrFailed payload encode cause or causes as
failure ID strings. Append a private `$nodes` list of variant records in
first-visit postorder, excluding the root. Resolve IDs only to earlier
nodes. Require the exact reachable order, no duplicate node IDs and no
references to the enclosing root. A non-composite child uses its own
ordinary record fields. The node table stays out of the guest value.
Sharing one race as both operands of the next race now costs two ID
references per level. Recursive inlining would double the payload per
level. FailureSchemaTest and the Python ValuesTest exercise 35 levels
and verify reference sharing after decoding.
