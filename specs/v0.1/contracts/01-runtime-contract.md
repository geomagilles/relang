# Runtime contract (required from S2)

Publish a versioned schema for the language state that must survive a restart.
The [canonical draft](../relang-spec-v0.1-canonique.md) and
[failure model](../relang-failures-proposal.md) define the values. The storage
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
     `sourceId: String` identifies the originating operation, including the
     parent-side spawn or compensation call. Inline forwarding preserves
     every field. Keep nested sources and failure IDs across wrappers.
     The `ExecutionRef` includes `executionId`, `functionName` and `parentExecutionId`.
   - `FunctionFailed` and `AndFailed` embed one failure in `cause`. `OrFailed`
     embeds one per operand in `causes`. Reject cyclic trees.
   - For `CompensationFailed`, preserve the optional original and nonempty
     source-ordered errors. Validate the forward IDs and complete failure
     causes, including nested compensation failures. Allow repeated forward
     IDs for distinct failed corrections declared by the same handler.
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
   For each [dispatch group](../relang-spec-v0.1-canonique.md#610-limiting-action-dispatch),
   save the limit, distinct member IDs, occupied slots and withdrawals.
   Preserve action creation ordinals. Restore every reservation of a
   shared action together. A queued action must hold no reservations.
   Commit each refill with the triggering event, coordination decisions and
   any resumed caller's cancellation requests. Keep slots across attempts
   and reconciliation. Preserve limits on work surviving successful closure.
   Retain the recovery data needed for pending operations, including their
   stable identities, original arguments, binding versions, saved budgets,
   effective retry policy, attempt records, timer deadlines and signal deliveries. Before an unprotected
   redispatch, persist evidence that every earlier attempt had no effect
   and cannot still take effect, including delayed requests and stale sends.
   A negative provider lookup alone leaves the outcome uncertain.
   Store unresolved operation IDs independently of a committed race winner.
   On restore, keep the workflow suspended until every uncertain operation
   requiring reconciliation has cleared. Retain the evidence after host
   cancellation without reopening a closed execution.
   Commit the eligible surviving intents with `Completed`. Recover their
   queue positions, delivery evidence and policies without reopening the
   parent. Keep their status observable even after ordinary logs expire.
   Record a spawn deadline and its parent-side resolution independently
   of the child's terminal state. If the deadline wins, durably request
   child cancellation in the same commit. If cancellation prevents child
   creation, persist the exclusion of stale attempts and `FunctionCanceled`
   on the pending spawn together. Reconcile uncertain creation by identity.
4. Commit a creation-time `compensateWith` registration with the original
   intent. Persist the handler reference, required values and operation ID.
   Enforce a single registration per logical operation, including aliases.
   Check the resolved `or` precondition before loser-only compensation.
   At entry commit the call ID, target set, winner exclusions, source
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
  completion. Reject missing source identifiers and invalid family/error pairs.
- At root and child boundaries, round-trip a directly returned failure and
  a propagated failure as `Failed(f)`, and a list containing that failure as
  `Completed([f])`. Check the child and its parent's handle independently.
- Test reading older and newer formats. After S2, document schema changes in a
  short RFC with migration or explicit refusal tests. Apply the
  [snapshot RFC policy](../../../development/decisions/05-snapshot-rfc-policy.md) from S6.

## Snapshot RFC for failure sources and recovery

**Scope.** This is a specification change for the planned snapshot format.
The runtime implementation must supply reader and restart test results
under the [snapshot RFC policy](../../../development/decisions/05-snapshot-rfc-policy.md).

**Change.** To correlate failures after recovery, change `FailureMeta.sourceId`
from `String?` to `String`, including nested failures. Persist the call ID
for each compensation, allow multiple failed corrections per forward ID
and keep one handler association per operation. Preserve the evidence
for pre-creation cancellation and the surviving intents specified above.

**Compatibility.** Include language semantics and linked signatures in
`codeVersion`. Version the persisted format separately. Before dispatch,
refuse an unsupported encoding or missing source identity, retaining the
original state. Never derive a source from the failure ID. An older reader
must refuse an unsupported newer format even for the same entry point.

**Verification and rollout.** Exercise both reader directions, including
an absent nested source, and the [restart scenarios](../conformance/03-golden-resume-tests.md#scenarios-and-checks)
for cancellation, correction failures and successful closure. Deploy matching
readers and bindings before routing new executions to a new writer. On
rollback route new starts to the previous build. Keep each matching build
available for existing executions and outstanding intents until they settle.
