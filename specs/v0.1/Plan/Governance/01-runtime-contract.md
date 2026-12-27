# Runtime contract (required from S2)

Publish a versioned schema for the language state that must survive a restart.
The [canonical draft](../../relang-spec-v0.1-canonique.md) and
[failure model](../../relang-failures-proposal.md) define the values. The storage
format must preserve their meaning across serialization.

## Minimum persisted data

1. Preserve the execution identity, creation time, parent link, lifecycle state,
   stack, program counter, locals, logical counters and version metadata
   (`snapshotVersion`, `codeVersion`, `stateVersion`, `capturedAt`).
   Preserve queued events and their processing order. Commit one event
   with all resulting commands, local withdrawals and the continuation at
   suspension or the terminal outcome. Retry an interrupted event first.
   Include partially evaluated operands and active collection traversals.
   Preserve one workflow continuation per execution. For every immediate
   collection lambda, a direct wait and a wait inside a helper must restore
   the same input position before any subsequent invocation can begin.
   Save the selected `catch` branch, original failure binding and fallback progress.
   Restore the current invocation, index, partial results and cached sort keys.
2. Encode the concrete variant of the sealed `Failure` type and its declared fields.
   - Every variant carries `meta` with `id`, `sourceId`, `failedAt` and `execution`.
     The `ExecutionRef` includes `executionId`, `functionName` and `parentExecutionId`.
   - `FunctionFailed` and `AndFailed` embed one failure in `cause`. `OrFailed`
     embeds one per operand in `causes`. Reject cyclic trees.
   - For `CompensationFailed`, preserve the optional original and nonempty
     source-ordered errors. Validate the forward IDs and complete failure
     causes, including nested compensation failures.
   - Preserve `FunctionPanicked.panicId`. Store a panicked execution's own
     terminal record separately from `Failure`.
   - Validate each `ActionFailed.actionError` against its `actionType` on write and read.
   - Preserve `OrFailed.meta.sourceId` and `AndFailed.meta.sourceId`. Store the
     composite and ordered branch references in the awaitable table for
     coordination, recovery and recursive cancellation.
3. Preserve each awaitable's identity, creation time, status, resolution
   time, decision and any available payload or failure. Record the durable resolution order
   separately from timestamps. For `earliest`, save the threshold, distinct
   inputs and first positions, predicate captures and ordered acceptances.
   Preserve direct winner identities and collection progress independently.
   Align outcomes with selected handles even across a second suspension.
   Distinguish a met threshold (including zero), a successful `none` and
   a pending decision. Restore aliases to the same entry.
   For each [dispatch group](../../relang-spec-v0.1-canonique.md#610-limiting-action-dispatch),
   save the limit, distinct member IDs, occupied slots and withdrawals.
   Preserve action creation ordinals. Restore every reservation of a
   shared action together. A queued action must hold no reservations.
   Commit each refill with the triggering event, coordination decisions and
   any resumed caller's cancellation requests. Keep slots across attempts
   and reconciliation. Preserve limits on work surviving successful closure.
   Retain the recovery data needed for pending operations, including their
   stable identities, original arguments, effective retry policy, attempt
   records, timer deadlines and signal deliveries. Before an unprotected
   redispatch, persist evidence that every earlier attempt had no effect
   and cannot still take effect, including delayed requests and stale sends.
   A negative provider lookup alone leaves the outcome uncertain.
   Store unresolved operation IDs independently of a committed race winner.
   On restore, keep the workflow suspended until every uncertain operation
   requiring reconciliation has cleared. Retain the evidence after host
   cancellation without reopening a closed execution.
   Record a spawn deadline and its parent-side resolution independently
   of the child's terminal state. If the deadline wins, durably request
   child cancellation in the same commit.
4. Commit a creation-time `compensateWith` registration with the original
   intent. Persist the handler reference, required values and operation ID.
   At compensation entry commit the target set, winner exclusions, source
   order, original failure and all required cancellation requests together.
   Preserve per-target progress, ordered corrective handle IDs and results. Store
   groups created inside a handler with ordinary dispatch state (item 3).
   Aliases and restarts reuse the returned handles, including a recorded empty list.
   Never invoke an unused registration on closure.
5. Keep operational attempt telemetry separate. A runtime report uses
   `failureId = failure.meta.id`. Dropping that report must leave matching,
   propagation and local branch inspection unchanged.

## Deliverables and compatibility checks

- Publish a typed schema, for example `runtime-contract-v1.json`, with a guide
  mapping each persisted value to its language type. Exclude live Truffle nodes,
  host resources and other process-local objects.
- Retain the original build and bindings until surviving intents no longer depend on them.
- Round-trip each variant, nested spawned failures and aggregates with reordered
  completion. Reject missing composite identifiers and invalid family/error pairs.
- At root and child boundaries, round-trip a directly returned failure and
  a propagated failure as `Failed(f)`, and a list containing that failure as
  `Completed([f])`. Check the child and its parent's handle independently.
- Test reading older and newer formats. After S2, document schema changes in a
  short RFC with migration or explicit refusal tests. Apply the
  [snapshot RFC policy](05-snapshot-rfc-policy.md) from S6.
