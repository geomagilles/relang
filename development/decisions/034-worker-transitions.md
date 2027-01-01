# RFC 034 — Worker transitions

Accepted 2027-01-01 for [083](../versions/083-worker-transitions/README.md).
Apply [v0.1 §§9.1–9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries)
and the [snapshot policy](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md).

Use one trusted module per deployment. Extend RFC 028 storage with
worker_loop_schema version 1, worker_emission keyed by execution and
input, worker_quarantine for rejected frames and worker_outbox keyed by
intent. Do not mix inbox codecs. Reject earlier and later versions.
Drain or restore database, modules, worker and transports together.

Use RFC 029 canonical StepRequest payloads without state or host time.
Persist exact receipt before acknowledgment. Pin first emission before
Core. Lock the owner and recheck the selected head. Preserve blocked
replies across trusted controls. Record StepResponse evidence and each
Dispatch as a COMMAND payload in Core order.

Adapt Lemline AbstractOutbox and WithOutboxRepository. Claim the first
unsent intent per execution for 30 seconds, publish outside the state
transaction and confirm only the matching claim. Retain sent rows for
replay instead of scheduled cleanup. Duplicate frames cannot authorize
another effect. Echo returns identical correlated completions.

RFC 008 assigns execution decisions to Core. Use WorkerEngine for this
database host. Keep RFC 009 managed runner ownership, CLI, existing
file recovery and native ABI independent. No broker dependency in Core.
Test failure before and after commit and replay after publication with
all four transport profiles.

Bind the deployment to the compiled module ID. Record the original
receipt, priority and pending position with first emission. Store
rejected frames once by SHA-256 with a reason. Keep the serialized
StepResponse as EVIDENCE keyed by input ID. For RFC 008 command IDs
use cmd- plus lowercase SHA-256 hex of execution ID, event ID and
zero-based decimal command index joined with NUL in UTF-8. Both IDs
exclude NUL. Keep the operation ID separately. Echo reply IDs use
echo- plus the digest of the complete command envelope.

The outbox keeps operation_id with claimed, withdrawn and sent flags.
Serialize claims and state commits with the execution owner lock. Mark
resolved or never-claimed canceled operations withdrawn in the state transaction.
Provide RFC 016 withdrawal proof under the owner lock for unclaimed
operations without a queued reply. Replay previously claimed echo
commands under their original keys to reconcile uncertain publication.
Preserve earlier claim evidence even for a lost confirmation. Scan
pending inbox and eligible outbox rows independently of the brokers.
