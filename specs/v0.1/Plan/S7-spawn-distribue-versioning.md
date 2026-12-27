# S7 - `spawn`, Distributed Boundary, and Resume Versioning

## Objective

Introduce the distributed execution boundary without breaking the durability contract.

## Scope

IN:

- `spawn f(...)` -> `*T`.
- child execution with `self.id`, `self.parentId`.
- parent-side wrapping with `FunctionFailed.cause`.
- minimal `codeVersion` / `stateVersion` policy.

OUT:

- complex production multi-region scheduler.
- full multi-version migration.

## Spec References

- `relang-spec-v0.1-canonique.md` (spawn + versioning)
- `relang-execution-model.md`
- `relang-failures-proposal.md`

## Implementation Sequence

1. Implement child-launch plan:
   - derive the child ID from the parent ID and committed creation ordinal,
   - set `parentId` and make duplicate launches reattach to that child,
   - serialize arguments and reject execution-local handles recursively.
2. Implement local scheduler, then abstract distributed scheduler.
3. Implement `await spawn`:
   - child success -> value,
   - child failure -> `FunctionFailed` with `cause`,
   - child panic -> `FunctionPanicked` with `panicId`.
4. Request best-effort cancellation of pending children when the owner fails,
   is canceled or panics. Let them continue after successful completion.
   Preserve the first terminal outcome. Keep earlier cancellations and deadlines in force.
   Serialize cancellation with creation. Resolve a pending spawn as `FunctionCanceled`
   once the runtime has durably excluded any child and blocked stale creators.
   Reconcile uncertain creation by identity. If the child exists, request cancellation.
   [Responsibility for late effects](../design-decisions.md#integration-checklist) after
   `FunctionTimedOut` remains open.
5. Add version metadata:
   - `codeVersion` covering compiled modules, linked action signatures and language semantics,
   - `stateVersion` on snapshot.
6. On resume:
   - retain the original build and bindings while live executions or surviving work require them,
   - restore only the original compiled module set with supported state,
   - refuse mismatches with `IncompatibleCode` and leave saved state unchanged.
7. Expose state, version, committed decisions and outstanding work separately in
   [runtime diagnostics](../relang-spec-v0.1-canonique.md#94-runtime-diagnostics).

## Explicit Error Management and DevEx Tasks

1. Add dedicated distributed diagnostics for:
   - child `FunctionFailed`,
   - `codeVersion/stateVersion` incompatibility,
   - cross-version resume refusal.
2. Add parent/child correlation in errors:
   - `self.id`,
   - `parentId`,
   - child execution id.
3. Add operations-oriented `help:`:
   - required and available code versions,
   - route the execution to the original build.
4. Ensure cross-boundary errors preserve:
   - stable code,
   - readable causality.
5. Add DX regression tests for parent/child/grandchild chains.

## Deliverables

- Observable parent/child execution pipeline.
- Compliant cross-boundary propagation.
- Active versioning gate.

## Mandatory Tests

- parent spawn child success.
- Queue three named children from [an inline `map`](../design-decisions.md#adr-91b--share-enclosing-bindings-with-inline-map). Increment one parent variable before each call. Check for argument values 1, 2 and 3 after a single commit and recovery. Reject `spawn { ... }` even without captures.
- parent spawn child failure -> `FunctionFailed` wrapper.
- parent->child->grandchild chain preserves cause.
- no duplicate child after a scheduler retry.
- effective child cancellation resolves a pending spawn with `FunctionCanceled`.
- cancel before creation and crash at commit. A stale launch cannot create the child.
  Preserve the spawn source ID and any earlier timeout.
- unsuccessful owner closure requests cancellation of previously unawaited children.
- successful owner closure leaves them running.
- parent spawn child panic -> `FunctionPanicked`, with the child still `Panicked`.
- incompatible `codeVersion` refusal preserves state for the original build.

## Risks and Safeguards

Risk: confusion between inline and distributed execution.

Safeguard:

- mirrored tests:
  - inline `f(...)`,
  - `await spawn f(...)`,
  compare failure shape.

Risk: tight coupling to scheduler implementation.

Safeguard:

- injectable scheduler interface + test fake.

## Definition of Done

- `spawn` is stable and compliant.
- Distributed execution boundary is observable and tested.

## End-of-Sprint Governance Gate

Mandatory before closure:

- `spec-delta` report: `Governance/04-spec-delta-review.md`.
- Conformance matrix update (status for touched requirements).
- Open-risk validation (accepted/replanned/fixed).
