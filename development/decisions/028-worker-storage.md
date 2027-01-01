# RFC 028 — Worker database transactions

Accepted 2027-01-01 for [077](../versions/077-worker-storage/README.md).
Apply [v0.1 §§3.2 and 9.1–9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries).
Extend RFC 008 with a separate JVM database host. Preserve Core step rules,
the file runner, CLI and the native edge in RFC 009. Database state
and managed file snapshots have independent formats.

## Schema 1

Use one database per deployment. Serialize schema creation and reject
unrecognized versions. An execution stores the trusted compiled bytes,
typed StepState and positive revision. Require matching execution ID
and module on every write and reload. Zero as expected revision means
create. Serialize writes by revision. Store input receipts, operation
evidence and outgoing intents under execution-scoped IDs. Each category
has an independent identity space. Preserve intent order within a revision.
Commit the checkpoint and all related rows atomically. Duplicate input
with identical bytes changes nothing. Reject conflicting bytes, stale
revisions and mismatched code. Keep evidence through closure and restart.
No automatic deletion.

Use JDBC transactions on SQLite and PostgreSQL. Reuse Lemline's pattern
of passing the transaction connection to repository operations. A separate
connection would allow partial publication. No provider I/O in a transaction.
No import of Lemline code. Delay messaging and scheduling until their
respective increments. No change to Core formats or canonical references.

## Recovery

Crash before commit restores the previous revision. After commit,
reconcile a lost acknowledgment by input identity. Test both outcomes in
fresh processes, concurrent migration and adjacent schema rejection.
Drain before rollback or restore the complete matching database and
application backup with writers stopped. No legacy reader is supported.

## Rollout and evidence

Before enabling a database host, run migrate with the matching build.
Schema 1 uses worker_schema(singleton = 1, version = 1), worker_execution
keyed by execution_id with revision, module and checkpoint, and
worker_record keyed by execution_id, kind and record_id with revision,
ordinal and payload. The order key is unique per execution, kind and
revision. Kinds are INPUT, EVIDENCE and INTENT. Module, checkpoint and
payload are binary. The host supplies complete records and owns their
encoding. Transactions require a fresh connection with auto-commit on.
Only use the borrowed connection inside the transaction callback.

WorkerStoreTest passed on SQLite and PostgreSQL for version 0 and 2
refusal, concurrent initialization and fresh-process crashes before
and after commit. See [results](../versions/077-worker-storage/verification.md)
and [policy](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md).
Contracts 08 and 10 remain unchanged. No new Core runtime tag.

Execution and record IDs are nonblank Unicode without NUL or unpaired
surrogates. Read the immutable record prefix through the saved revision
when restoring a checkpoint across concurrent commits.

## Admission before evaluation

077 includes unconsumed inputs. In schema 1 worker_inbox_owner has one
execution_id primary key per execution, even before start. Serialize
admission and commit there. worker_inbox references that key and stores
record_id, payload, received_at and a positive position. IDs and positions
are unique within the pending queue of one execution. Remove the matching
head in the same commit that inserts its INPUT receipt. A failed
transaction leaves the head pending. Retain consumed identities for
deduplication. Use this API for durable handoff in 083.

Limit execution and record IDs to 1024 UTF-8 bytes each to fit combined
keys on standard PostgreSQL 8 KiB pages. Apply the same bound on SQLite.
SQLite takes the initial writer lock immediately, uses deferred mode
for driver follow-up transactions, then restores the configured mode.

received_at records receipt only. Under RFC 008 the host must separately
persist the first emission time before evaluation and preserve it across
retries. Integrate that responsibility in 083.

## Retained inputs and controls

Store priority (1 for trusted host controls, 0 for ordinary inputs) and
rejected (0 until permanently refused, then 1) on worker_inbox. Select
non-rejected controls first and preserve admission order within each
class. The first admission fixes the class. Serialize control admission
with consumption and recheck the selected head at commit. A newly admitted
control can require rolling back a speculative transition. Leave blocked
replies intact while committing blocker changes, resume or cancellation.
Reject only permanently invalid inputs such as a malformed start. Preserve
their identity and bytes against redelivery, even before an execution exists.
Reject controls before the start commits under the same owner lock.
