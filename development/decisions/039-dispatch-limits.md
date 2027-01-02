# RFC 039 — Commit action limits with admission decisions

Accepted 2027-01-02 after [review](https://github.com/geomagilles/relang/pull/138) and [verification](../versions/048-dispatch-limit/verification.md) for [048](../versions/048-dispatch-limit/README.md).
The [pinned §6.10](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#610-limiting-action-dispatch)
requires exact limits and stable membership. A restart cannot treat queued
actions as sent. Apply the [snapshot policy](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md).

Persist the positive integer as an integer LocalValue. Keep distinct request
identities ordered by creation. Freeze membership at suspension or successful
closure. Retain the reservation across uncertain attempts. Release it once
on a terminal outcome. Leave capacity vacant while a ready continuation
is blocked on reconciliation. Reject overlapping groups in 048 before sending.

- Managed version 9 adds required dispatch_limits field 9 to the state. Store each group's
  limit, member IDs and occupied IDs in creation order. Derive the queue from
  pending members without a reservation. Use the same values in JSON and Protobuf.
- ReLang-step/20 adds StepState.dispatch_limits with a limit and member ordinals
  per group. StepOperation.queued marks waiting members. Each pending admitted
  member occupies a slot. The command batch contains only new admissions.
  Successful closure retains the ledger. A failed owner suppresses even
  ungrouped new external actions as queued with cancellation requested.
  WorkflowRunner snapshot format 7 stores outstanding commands in creation
  order. At successful closure the outcome stays frozen. For a limited batch,
  return the updated host ledger with each refill even at the exact snapshot
  bound. Late digests and admission changes are external settlement data. The module tag changes to ReLang-step/20. ABI 3 stays unchanged.
- Extend [RFC 010](010-panic-record.md) with INVALID_CONCURRENCY and
  OVERLAPPING_LIMITS at the concurrency identifier. Reject malformed records.

Reject other versions. Drain active executions before upgrading. Roll back by
restoring the matching binaries, checkpoints and journal together. No migration.
Confirm backward and forward refusal, crash recovery and malformed state before
acceptance. Keep canonical contract changes in a separate specification PR.

## Verification

The [048 record](../versions/048-dispatch-limit/verification.md) covers
these JVM checks on the same candidate.

- EngineReplayTest rejects managed versions 8 and 10 in JSON and Protobuf.
  StepProgramTest and OrderedProductTest reject step/19 and step/21.
- DispatchLimitSnapshotTest rejects invalid membership and reservations
  after checksum recomputation. StepDispatchLimitTest checks late admission
  at the exact byte bound, fresh module loads and blocked withdrawals.
- GoldenRecoveryTest replays three command orders after process restarts
  in both formats. DispatchLimitRecoveryTest checks retries, uncertainties,
  child captures and closure. WorkerTransitionTest checks the database outbox.
- CheckIdentity, CheckManifest and CheckEvents in the external runner
  remain unverified through 049. The format 7 check rejects both neighbors.

The managed command journal assigns stable keys at creation. Its dispatch
records include queued intents. The runner gates attempts on reservations.
The raw step interface publishes only newly admitted commands.
Canonical references in contracts 08 and 10 remain maintainer work.
