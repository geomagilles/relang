# 021 — Persist explicit step timers

**Proposed for [040](../versions/040-durable-clock/README.md)** at
`3195b864788809ef6384afd13fcf26a0c424f2ac` under the
[snapshot policy](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md)
and [matching-build recovery](004-matching-build.md).

## Decision

Keep the managed timer contract. Extend the raw step protobuf with TimerFired
(request 17, operation ID and explicit signed fired_at), registrations (response
11), withdrawals (12) and a retained settlement on panic (13). State field
15 stores each timer's identity, creation ordinal and UTC reading, optional
relative duration, exact deadline, resolution order, firing or cancellation
and withdrawal. Check consistency on restore before accepting another event.
Overflow panics before registration. A past deadline only becomes eligible
after commit. Never infer a firing from elapsed time, loading state or Tick.

QueuedReply field 12 stores TimerFired. The host input kind is timer, with
the operation ID, acceptedAt for the observed firing, emittedAt for the event
and the serialized TimerFired body. The raw response lists new registrations.
The reference store projects the full live schedule for restart and checks
the projection before use.

The reference runner persists registrations and queued firings with separate
firing and emission times. Commit event consumption, new commands, withdrawals
and state together. Recover either side of the commit after a crash. Process
equal-time events in queue order. Preserve the actual firing result across
repeated reads and use emission time for awakened guest code.

## Compatibility and rollout

Additive protobuf fields keep the byte buffer ABI. An older reader could
ignore a timer, so require matching runtime, generated bindings, program
and store. Deploy them together and reject mismatched recovery. Roll back
with the prior matching artifacts and their own checkpoint. No cross-build
migration. Maintainers own any canonical contract updates separately.

Record corruption, restart, cancellation and ordering evidence in
[verification](../versions/040-durable-clock/verification.md).
