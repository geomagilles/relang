# 005 — Atomic event commits

**2026-12-28 · Accepted after verification · [011](../versions/011-event-commit/README.md)**

[§9.1 at 2f7998c](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries)
requires one consumed event and all work it enables to commit together.
Committing during creation or after resolution alone lets a crash expose
an intermediate state. Recomputing a queue from ready handles loses arrival
order and can invoke a handler that the host never selected.

## Execution

Run the initial entry or apply one reply, signal match or timer firing.
Propagate that event through the graph and run awakened code until its next
wait or terminal result. Registering a receive leaves buffered input queued
for a later match. Managed workers use their existing checkpoint revision
and writer guard. Retire the intermediate COMMIT lifecycle and its automatic
suspension sites. JSON and protobuf worker field layouts stay unchanged.
If the awakened guest fails, commit the reconciled operation and the previous
continuation without speculative guest work. This covers a verified receipt,
a fenced no-effect verdict and expiry immediately before sending. Propagate
the guest error after recording the evidence. Local events without an external
verdict remain retryable at their previous revision.
After successful closure, an uncertain request blocks its own dispatch.
Other eligible requests may still run.

[StepState](../../relang-core/src/main/proto/step.proto) adds repeated
StepOperation at field 6 and int64 resolution_count at 7. Each record stores
the Dispatch (1), zero-based operation ordinal (2), UTC creation milliseconds
(3), SHA-256 of the completed LocalValue or empty bytes while pending (4),
resolution order or zero (5), failure flag (6) and argument digest (7).
Keep the argument until resolution. Then clear the argument and retain its
SHA-256 in field 7. Both reply and argument digests use the checkpoint
codec's protobuf encoding, including canonical NaNs. The runner keeps
the full unacknowledged command separately and checks it against the digest.
Keep operations in creation order, even on closure. Retain the immutable owner
result while recording late completions. A long history of IDs and digests
still counts toward the 16 MiB state limit. If this metadata alone reaches
the limit, smaller replies cannot recover that execution. Plan bounded runs.
Identical replies do nothing. Reject unknown IDs and conflicting replies.

## Reference store

Extend [004](004-matching-build.md) with `ReLang-runner/3` and step snapshot
format 2. Replace the final response payload with the serialized
[Journal](../../relang-runner/src/main/proto/runner_journal.proto), keeping the
SHA-256 and length prefix over that entire payload. Fields in the journal
are the StepResponse bytes (1), repeated ordered replies with the accepted
clock (2), publication map by operation ID (3), increasing revision (4)
and writer UUID (5). The library ABI and step module format are unchanged.

The standalone launcher resource begins with a step-mode boolean. In step
mode it contains the script basename (empty for a named module) as modified
UTF-8 followed by the exact module bytes. The basename only identifies script
diagnostics. Otherwise the existing entry flag and source payload follow.
The executable always includes its own reader.

Accept input separately from consuming it. Remove only the oldest reply in
the same atomic replacement as the new continuation and entire outbox. The
exclusive file lock fences competing processes. A prepared commit rechecks
writer and revision. A crash before replacement leaves the same first event
to retry. After replacement the next event sees all resulting commands.
A custom reply can pass structural checks and still fail when an awakened
continuation consumes it. For the first queued event, `correctNext` checks
the original value and operation ID. It retries the original event and permits
replacement only after a deterministic rejection for an invalid request (−2),
guest error (−4) or size limit (−6). The correction must itself commit at
the original clock before any later event. A successful replay, a different
operation ID or an internal error never authorizes replacement.
An internal runtime failure leaves the original queued event untouched.
The default echo binding checks the entire successful reply against its
argument before admission. A host supplying custom bindings must validate
its early replies before enqueueing. A committed result cannot be corrected.

Previously the late-delivery fixture in CheckReference kept B visible but
never delivered it after A completed the owner. It now resolves B once.
The queued and native events examples await all their commands. For any
program relying on suppression, remove the unwanted dispatch before using
the new host. Keep older executions on their original host. Failed owners
continue to suppress new sends.

An absent publication entry means unsent. Commit SENDING before invoking
a real sender, then SENT until acknowledgement. On restart acknowledge
SENT entries and any SENDING entry with a verified committed reply. A queued
reply prevents resending while awaiting consumption. Retry a still eligible
uncertain send with the same operation ID. The receiver must deduplicate it.
ACKNOWLEDGED removes the outbox entry. LOCAL records replayable evaluation with no external send.
Recheck eligibility for each invocation. Successful closure permits surviving
work. A failed result suppresses further sends. The prototype has no external
cancellation transport.

## Deployment and evidence

Deploy compiler, worker, host and reader together. Start in a separate store.
Refuse other envelopes and unsupported snapshot formats without changing
them. Restore the exact previous store and matching binaries together for
rollback. Pre-release scope excludes historical migrations. See the
[snapshot policy](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md),
[runtime contract](../../specs/v0.1/contracts/10-runtime-compatibility.md)
and [verification](../versions/011-event-commit/verification.md) for
CheckJournal, CheckIdentity, StepProgramTest and managed restart cases.
Canonical contract changes remain with the maintainer.
