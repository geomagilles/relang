# S6 - Canonical Failure Model, Coordination, Timers, and Signals

## Objective

Stabilize failure and coordination semantics, which are essential for correct durable orchestration.

## Scope

IN:

- sealed `Failure` variants and shared metadata.
- inline failure propagation.
- `and`/`or` awaitables.
- typed branch inspection in source order.
- `timer(...)`, `receive<T>()`.

OUT:

- `FunctionFailed` wrapping via `spawn` (S7).
- full external action families (S8+).

## Spec References

- `relang-failures-proposal.md`
- `relang-awaitables-proposal.md`
- `relang-timers-proposal.md`
- `relang-signals-proposal.md`

## Implementation Sequence

1. Implement the sealed `Failure` variants, `FailureMeta` and `ExecutionRef`.
2. Validate the [failure invariants](../relang-failures-proposal.md), including
   mandatory source IDs for aggregate failures and acyclic child failure chains.
3. Implement `try` propagation (same failure in inline execution).
   - Reject `try` on an operand that cannot fail or in a function whose return type excludes `Failure`.
   - Implement [panics](../relang-spec-v0.1-canonique.md#36-panic) for absent unwrap, failed `as` conversion, invalid list access and integer arithmetic.
4. Implement coordination:
   - Evaluate both operands from left to right and restore partially created handles.
   - Resolve `and` as `AndFailed` when a branch fails.
   - Resolve `or` with the first success or `OrFailed` when all branches fail.
   - Leave pending operands running. Implement explicit `cancel()` through the composite graph.
   - Implement collection `await` with [identity, order and threshold rules](../relang-spec-v0.1-canonique.md#68-selection-and-bounded-batches).
5. Link aggregates to the composite by `meta.sourceId`. Commit `AndFailed.cause`
   and `OrFailed.causes` in source order with the resolution.
6. Persist the absolute timer deadline `fireAt` at creation.
7. Implement the [signal contract](../relang-signals-proposal.md), including
   durable acceptance, deduplication, buffering and atomic consumption.
8. Serialize read-only introspection with transitions. Commit pending reads
   and their continuation before any dependent code runs.

## Explicit Error Management and DevEx Tasks

1. Standardize coordination diagnostics:
   - `and` fail-fast,
   - `or` all-failed,
   - timeout/signal errors.
2. Render the concrete variant and `failure.meta.id`. Follow
   `FunctionFailed.cause` for child failures and inspect composite branches in
   source order for `OrFailed` and `AndFailed`.
3. Add contextual `help:` guidance:
   - manual retry,
   - fallback via `or timer(...)`,
   - expected signal guidance.
4. Add secondary notes:
   - source arm/awaitable that produced the failure.
5. Add `Failure` UX tests:
   - readable message without runtime-object internals.

## Deliverables

- v0.1-compliant failure semantics.
- Stable coordination behavior.
- Durable timers/signals.

## Mandatory Tests

- Panic on absent unwrap, failed `as` conversion, invalid list access and [integer arithmetic errors](../relang-operators-proposal.md#integer-boundaries). Check that each safe form returns `none` and still evaluates every operand.
- Check `id`, `createdAt` and [identity comparison](../relang-equality-proposal.md#11-awaitable-equality) on primitive and composite handles after an annotation, reassignment, parameter binding, merge or extraction.
- Preserve the result of a pending status read across a crash and a later transition.
- `and` returns `AndFailed` on branch failure. Inspect sibling state after resume.
- `or` returns the first success, including after an earlier branch failed.
- If every branch fails, `or` returns `OrFailed`. Complete branches in reverse order
  and check `causes` stays in source order.
- Check that a decided `or` or `and` cancels nothing and that a shared operand can still satisfy another composite.
- Distinguish a task win, a timer win and `OrFailed` in the timeout pattern.
- Deliver a signal before registration, during suspension and across a restart.
  Test duplicate messages and two competing receives of the same type.

## Risks and Safeguards

Risk: confusion between domain errors and runtime `Failure`.

Safeguard:

- explicit tests for domain vs infrastructure errors.

Risk: confusing completion order with branch order.

Safeguard:

- index each branch by its position in the source expression.

## Definition of Done

- Failure model and coordination validated by conformance tests.
- timers/signals operational with resume.

## End-of-Sprint Governance Gate

Mandatory before closure:

- `spec-delta` report: `Governance/04-spec-delta-review.md`.
- Conformance matrix update (status for touched requirements).
- Open-risk validation (accepted/replanned/fixed).

## Additional S6 Gate (Snapshot RFC Policy)

- Activate policy `Governance/05-snapshot-rfc-policy.md`.
- Require an RFC for every persisted schema change.
- Add CI control (or PR checklist gate) that blocks changes without RFC reference.
