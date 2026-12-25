# Runtime contract (required from S2)

Publish a versioned schema for the language state that must survive a restart.
The [canonical draft](../../relang-spec-v0.1-canonique.md) and
[failure model](../../relang-failures-proposal.md) define the values. The storage
format must preserve their meaning across serialization.

## Minimum persisted data

1. Preserve the execution identity, creation time, parent link, lifecycle state,
   stack, program counter, locals, logical counters and version metadata
   (`snapshotVersion`, `codeVersion`, `stateVersion`, `capturedAt`).
2. Encode the concrete variant of the sealed `Failure` type and its declared fields.
   - Every variant carries `meta` with `id`, `sourceId`, `failedAt` and `execution`.
     The `ExecutionRef` includes `executionId`, `functionName` and `parentExecutionId`.
   - Only `FunctionFailed` embeds a child failure in `cause`. Reject cyclic chains.
   - Validate each `ActionFailed.actionError` against its `actionType` on write and read.
   - Preserve `OrFailed.meta.sourceId` and `AndFailed.meta.sourceId`. Store the
     composite and ordered branch references in the awaitable table. The typed
     `awaitables()` helper must return the same handles in source order after resume.
3. Preserve each awaitable's internal identity, creation time, status, resolution
   time and result or failure when resolved. Restore aliases to the same entry.
   Retain the recovery data needed for pending operations, including their
   stable identities, original arguments, effective retry policy, attempt
   records, timer deadlines and signal deliveries.
4. Keep operational attempt telemetry separate. A runtime report uses
   `failureId = failure.meta.id`. Dropping that report must leave matching,
   propagation and local branch inspection unchanged.

## Deliverables and compatibility checks

- Publish a typed schema, for example `runtime-contract-v1.json`, with a guide
  mapping each persisted value to its language type. Exclude live Truffle nodes,
  host resources and other process-local objects.
- Round-trip each variant, nested spawned failures and aggregates with reordered
  completion. Reject missing composite identifiers and invalid family/error pairs.
- Test reading older and newer formats. After S2, document schema changes in a
  short RFC with migration or explicit refusal tests. Apply the
  [snapshot RFC policy](05-snapshot-rfc-policy.md) from S6.
