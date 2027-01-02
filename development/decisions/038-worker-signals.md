# RFC 038 — Separate durable signal acceptance from matching

Accepted 2027-01-02 for [087](../versions/087-worker-signals/README.md).
Apply [v0.1 §§9.1–9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries)
and the [snapshot policy](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md).

Use worker loop schema 5. Reject adjacent versions and restore a matched
host and database or drain and recreate. Preserve Core snapshots and
RFC 029 frames. Compare Lemline ListenerRepository's listener correlation
with the authoritative Core StepProgram.nextSignal selection. Persist
match readiness and receipt references alongside the committed event.
Each valid retry under another transport ID adds a worker_signal_replay
row retaining that full frame for identity conflict detection. Keep
rejected handoff identities across target creation and broker retries.
Accept offers in order even when earlier ordinary inputs are parked.
Do not duplicate the language's matching logic in SQL.

The transport message ID identifies one durable handoff. The execution
and signal ID identify a logical acceptance. Validate typed payloads in
Core, including duplicates after closure. Preserve the original evidence
reference and acknowledge the sender only after the acceptance commit.
Reject unknown executions, invalid types, conflicting retries and new
signals to a closed target. Broker confirmation means durable handoff or
recorded rejection. Recheck buffered FIFO pairs under the execution lock
for every explicit match. Verify duplicate delivery, competing workers,
cancellation, admission limits and restart on both databases.

Persist the record ID and reason in worker_stalled when ordinary
evaluation cannot commit a supported command, exceeds transport size
or fails permanently. Park the transition without consuming it. Preserve
signal admission and replay while parked. Cancellation clears the mark.
While stalled, refuse non-cancel controls and block new outbox claims,
provider attempts and child creation. Allow reconciliation of prior
attempts and reporting of existing children.
