# RFC 036 — Durable runner attempts

Accepted 2027-01-01 for [085](../versions/085-worker-actions/README.md).
Apply [v0.1 §§9.1–9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries)
and the [snapshot policy](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md).

Worker loop schema 3 adds worker_action admission, retry eligibility
and worker_attempt history to the same database. Reject adjacent schema
versions and mismatched deployment policies. Drain and recreate or
restore matched host and database. Preserve Core snapshots and RFC 029.

Validate delivery against the exact committed intent. Serialize admission,
attempt reservation and outcome recording under the execution lock. Commit
an uncertain attempt before provider I/O. Use a fresh attempt ID and the
original stable command key. Reconcile only that attempt until the provider
confirms the outcome or fences every possible sender and proves absence.
A retry respects the saved delay, budget and deadline. Lease expiry and
broker redelivery cannot authorize provider retries. Retain evidence on
closure and commit verified outcomes to the owner's local inbox.

Adapt Lemline request handling and retry scheduling using ReLang linked
bindings, typed HTTP responses and an injected provider in relang-runner.
Exercise duplicate delivery, lost replies, stale senders, policy exhaustion,
cancellation and restart. Keep Core free of worker and provider dependencies.

Store optional linked overrides in worker_policy as serialized action
timeouts for future commands. Reject invalid static settings before
binding. For each admitted operation track READY, UNKNOWN, OUTCOME
(awaiting consumption) or DONE. Sample the host clock after I/O to
decide timeout and backoff. Retain all attempts after resolution.

Use the committed command key for provider deduplication and the
attempt ID to reject stale callbacks. A fence covers every earlier
sender, including one paused between reservation and provider I/O.
Exclude UNKNOWN and OUTCOME from deadline ticks until the owner
consumes the verdict or a fence releases the operation for retry.
If the last fence releases a saved winner, persist its Resume at
ordinary inbox priority. Host blockers must retain this continuation.
Reserve priority bypass for trusted host controls.

A shared command destination may carry both linked actions and echo.
Inspect the dispatch before choosing a handler. A misrouted committed
echo requests redelivery so the host can route it correctly.
