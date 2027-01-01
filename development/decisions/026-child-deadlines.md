# RFC 026 — Child deadlines

Accepted 2027-01-01 for [043](../versions/043-child-deadlines/README.md).

Under pinned §§6.7 and 9.3, a deployment can supply a positive
millisecond timeout per named target. Capture both duration and exact
deadline when committing an intent. Reject unsafe paths until 058.
InvalidPolicy leaves the transition uncommitted. Repair and resume
with the saved event time. Keep a previously committed policy unchanged.

Use ReLang-step/18 to persist the compiler's effect proof and the
existing dispatch deadline fields. Separate child overrides from action
timeouts even for homonymous targets. On a winning scheduler event,
persist FunctionTimedOut and request cancellation together. A delayed
child report cannot overwrite the resolution. A child already created
has its own independent record. A timer race does not cancel the loser.

Keep parent, child, policy and journal in the same backup. Drain or
restore matching artifacts and stores together. Reject mismatched builds. Keep
canonical references separate. Native verification is deferred to 044.

## Persisted contract

StepOperation.child_timeout_at (optional int64 field 10) records the
observation time only for a winning child deadline. FunctionTimedOut
requires that evidence. On a closed parent only the new timeout ledger
fields, including the cancellation flag and reason, may grow beyond the
snapshot budget alongside existing settlement metadata. Keep charging
the original deadline and result.

RLC1 retains Spawn (6) for ordinary intents and adds timed Spawn (7).
Managed invalid_policy_action accepts spawn:<target>. Every canceled
spawn requires a published RequestCancellation. The managed journal tag
stays unchanged. Older workers reject unknown command 7 or a nonzero
spawn deadline. The new reader validates the command against the stored
intent and rejects missing cancellation evidence. Step readers reject
a mismatched module version.

See [verification](../versions/043-child-deadlines/verification.md) for
JournalCodecTest, ChildDeadlineWorkerTest, ChildDeadlineStepTest and
StepClosedTest covering decoding, rejection and crash recovery.
