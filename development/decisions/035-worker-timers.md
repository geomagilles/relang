# RFC 035 — Worker timers and deadline ticks

Accepted 2027-01-01 for [084](../versions/084-worker-timers/README.md).
Apply [v0.1 §§9.1–9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries)
and the [snapshot policy](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md).

Apply [§6.5](../versions/084-worker-timers/README.md) with worker loop
schema 2. Keep the RFC 028 store and RFC 029 envelope unchanged. Refuse
older and newer loop versions. Drain and recreate or restore the matching
database and host together. No Core format changes.

Commit an indexed worker_due projection of the durable StepState timer
and action ledgers. Store UTC milliseconds, creation ordinal, execution,
operation and kind. Preserve the deployment echo timeout with the module.
Scan for eligible executions ordered by earliest deadline then ID.
Lock the owner, recheck, and admit one TimerFired or Tick to the local
inbox with a worker_clock_pending marker in the same transaction.
Choose by deadline then creation ordinal. The observation records actual
firing time. First emission to Core remains a separate durable timestamp.
Clear the marker on consumption or rejection. Replay never rearms a
withdrawn or resolved operation. Tick settles eligible actions in Core
order and does not fire a timer.

Adapt Lemline WaitRepository and AbstractScheduledTask into a bounded
host-driven poll. Atomic local admission replaces a cross-system claim
lease. No background thread, implicit wakeup or provider invocation.
Exercise TimerScenario timing, rollback, poller competition, process
loss after enqueue and adjacent-version rejection.

Under §9.3 retain InvalidPolicy diagnostics and per-execution overrides
in worker_policy. Keep the rejected transition uncommitted with the
original input and clock. Require manual repair before another attempt.
Allow cancellation from the durable admission position. Saturate outbox
lease expiry at the largest UTC millisecond without changing deadlines.

Core excludes cancellation-requested actions from Tick. An uncertain
prior claim on pure echo retains the same command identity for outcome
recovery even after its original deadline. No first claim or fresh
provider attempt is permitted. A queued cancellation supersedes blocked
control retries. Reject a start that cannot retain its admission image.
