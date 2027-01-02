# RFC 037 — Serialize spawn creation and cancellation

Accepted 2027-01-02 for [086](../versions/086-worker-children/README.md).
Apply [v0.1 §§9.1–9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries)
and the [snapshot policy](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md).

Use worker loop schema 4. Reject adjacent versions, restore matching
host and database together or drain and recreate. Preserve Core snapshots,
action attempts and envelope encoding. Pin child timeouts and allow
per-execution correction of future policy.

Persist local spawn intents with their parent checkpoint. Keep the
command in worker_record and use worker_spawn instead of a broker
outbox for local child creation. Reserve Core's version 3 UUID namespace
for child execution IDs. Lock parent before child for creation, cancellation
and reporting. Single-owner steps never lock an ancestor. Commit a
deferred child admission and a local Resume together. Record terminal
time under the child lock. A separate bounded poll delivers ChildReported
from that immutable outcome. A report cannot change a prior winner.

Cancellation under the parent lock either prevents creation permanently
and queues proof of absence, or requests cancellation of the existing
child. Retain the child's own terminal state and successful background
work. Preserve the parent deadline winner even if the child panics.
Adapt Lemline ParentRepository correlation without importing its fork
execution model. Test competing workers, delayed reporting, crash recovery,
suspending defaults and deadlines on the current deployment.

Persist worker_limit diagnostics outside the snapshot budget for a
retained inbox event such as the first child Resume or a parent report.
Keep the input and its original emission. Suppress automatic retries
under the pinned profile while allowing host or parent cancellation.

For permanent first-evaluation or report failures, record owner,
input, child and reason in worker_child_fault alongside the quarantined
input. These failures have no guest outcome. The host can inspect and
cancel. Keep subsequent deadline ticks eligible.
