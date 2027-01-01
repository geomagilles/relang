# RFC 024 — Durable step signals

Accepted 2027-01-01 for [041](../versions/041-approval-signals/README.md)
under the pinned §§6.6, 9.1 and 9.3 and contract 05. Follow RFC 004
matching-build refusal and RFC 005 atomic commits.

Extend StepState with an ordered retained signal ledger and receive
registrations. Use the existing operation sequence, resolution orders,
LocalValue and qualified signal declarations. SignalAccepted targets
an execution and signal ID with a channel and typed value. Persist before
acknowledging. SignalMatched names the pair and can consume only one
eligible message in a separate transition. Keep the receipt on closure.
Combining these events would prevent a ready caller from withdrawing a
receive before the next match. Preserve the committed match on panic.

Additive protobuf fields do not change the C signature. Readers missing
the new event could lose buffered messages. Deploy matching compiler,
engine, bindings and journal together. Refuse mismatched builds in either
direction. Drain before upgrading or roll back with the original store
and binaries. Keep canonical contract edits separate.

## Recovery

The reference journal uses QueuedReply fields 16 and 17 for the chosen
match and the accepted message. A committed acceptance is evidence for one
retained entry. A pending match carries the event clock. Recheck the pair
on restart, then commit consumption and continuation together. A panic
outside the snapshot records the pair and its time for closePanic.
Keep managed ABI 3 unchanged. The JVM worker already uses these two logical
events with separate durable publications.

[041 checks](../versions/041-approval-signals/verification.md) exercise
before and after publication crashes, conflicting IDs, FIFO withdrawal,
oversized payload rejection and closure. Apply StepProgramTest compiler
identity and EngineReplayTest binding refusal in both version directions.
The native suite remains deferred to 044.
