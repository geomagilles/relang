# S6 - Canonical Failure Model, Coordination, Timers, and Signals

## Objective

Stabilize failure and coordination semantics, which are essential for correct durable orchestration.

## Scope

IN:

- sealed `Failure` variants and shared metadata.
- local `catch` recovery and inline failure propagation.
- explicit compensation of registered effects and durable correction state.
- `and`/`or` awaitables.
- direct handle selection with `wait`, outcome collection with `await` and composite failure causes in operand order.
- `timer(...)`, `receive<T>()`.
- `concurrency(n)` on lists of handles with simulated external actions.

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
   required `meta.sourceId` on every failure, acyclic causes and nonempty correction errors.
   Allow multiple failed corrections with the same forward ID. Preserve nested metadata.
3. Normalize `!T` to `T | Failure` before type checking. Infer or check the alternative.
   - Implement lazy fallback expressions and `catch { f -> ... }`. Save the selected branch on suspension.
   - Resolve `catch return` and `catch { f -> return f }` to the same enclosing `fn` through nested immediate collection lambdas, including a `find` inside a `reduce`. A named helper keeps its own target. Reject returns crossing deferred predicates or compensation handlers ([ADR 9.1a](../design-decisions.md#adr-91a--let-return-in-map-exit-the-enclosing-function)).
   - Reject `catch return` on an operand that cannot fail or in a function whose return type excludes `Failure`.
   - Implement [panics](../relang-spec-v0.1-canonique.md#36-panic) for absent unwrap, failed `as` conversion, invalid list access and integer arithmetic.
4. Implement coordination:
   - Evaluate both operands from left to right and restore partially created handles.
   - Resolve `and` as `AndFailed` when a branch fails.
   - Resolve `or` with the first success or `OrFailed` when all branches fail.
   - Preserve pending operands, including queued actions. Implement explicit `cancel()` through the composite graph.
   - Infer `Awaitable<T, S>` with direct operands. Reject `wait` after a `*T` annotation hides the source. Keep `await` valid.
   - Widen mixed handle results in lists and transformations. Preserve the source union only when every source is visible. Compare direct handles by identity across result types. Keep structural equality of data containing handles disabled.
   - Implement `wait h` as `!S` and `await h` as `!T`. Check `await (wait h)` including stored failures, products and optional selections. Preserve `catch return` as an early function exit with the original failure.
   - Implement `await tasks` in input order and `earliest` with [identity, order and threshold rules](../relang-spec-v0.1-canonique.md#68-selecting-from-a-list).
   - Count successes by default, resolving a shortfall as soon as certain. Record the predicate at construction. Evaluate every unaccepted handle at activation and on each subsequent event while open. Record each first acceptance and decide shortfall after the final pass.
   - Restore direct winners and distinguish a pending decision, `[]` and `none`. Resume pending collection after selection. Preserve acceptance order and keep item failures in their positions.
   - Apply [`concurrency(n)`](../relang-spec-v0.1-canonique.md#610-limiting-action-dispatch) to distinct uncommitted external actions through the whole graph. Preserve list positions and source visibility.
   - Require a positive `Int` before changing policy. Commit all intents. Select the earliest created eligible action, reserve every applicable slot atomically and skip blocked actions. Keep timers, receives and children independent.
   - Release all reservations once on terminal resolution. Refill after evaluating the wait and any resumed cancellations. Restore every group across a restart.
5. Link composite failures by `meta.sourceId`. Commit one decisive `AndFailed.cause`
   or all `OrFailed.causes` in source order with the resolution.
6. Compute the absolute timer deadline `fireAt` at creation and persist it with the command batch.
7. Implement the [signal contract](../relang-signals-proposal.md), including
   durable acceptance, deduplication and buffering. Commit each delivery
   with the resumed step and any receive withdrawals before the next match.
8. Read immutable `id` and `createdAt` fields and [status methods](../relang-lifecycle-proposal.md#2-read-only-inspection) locally. Preserve live observations at the next suspension.
9. Implement [explicit compensation](../relang-spec-v0.1-canonique.md#69-explicit-compensation).
   - Check the [deferred callback contracts](../design-decisions.md#adr-93--check-effects-through-helpers-and-captured-values) through inline helpers, fallbacks and nested traversals. Both callbacks require immutable captures and must finish without suspension. Only a compensation handler may enqueue work.
   - Accept `*U` or `[*U]` as the handler result. Preserve the receiver's type. Observe each returned correction directly. Warn about known fail-fast joins in either form, without expanding them or rejecting them.
   - Permit one registration per logical operation. Require a resolved `or` at entry to `compensateLosers()`. Reject provable violations at compile time. Otherwise check at runtime and panic before changing registrations or targeting effects.
   - Persist the compensation call's own operation ID. Atomically request cancellation of pending registered targets.
   - Protect shared winners for loser-only requests. Correct successes in parallel as they resolve.
   - Reject a concurrency argument on compensation calls during signature checking. Allow `concurrency(n)` inside a handler on the actions it creates. Persist each ordinary dispatch group independently.
   - Persist ordered corrective handles per target, including an empty result. Order errors by forward target and then by first list position. Preserve explicit sequencing.

## Explicit Error Management and DevEx Tasks

1. Standardize coordination diagnostics:
   - `and` fail-fast,
   - `or` all-failed,
   - timeout/signal errors.
2. Render the concrete variant and `failure.meta.id`. Follow
   `FunctionFailed.cause` for child failures and the decisive `AndFailed.cause`.
   Inspect `OrFailed.causes` and `CompensationFailed.failures` in source order.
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
- Stable coordination and explicit compensation across restarts.
- Durable timers/signals.

## Mandatory Tests

- Reject direct and indirect suspension in either deferred callback, including on an already resolved handle. Reject capture of an enclosing `var`. Allow explicit immutable snapshots, local mutation and recorded handle reads. Verify a compensation handler can return a named child's handle even if the child suspends.
- Check empty and committed lists with zero, negative and oversized positive limits. Only nonpositive limits panic. Verify creation order across reversed lists, aliases, overlapping composites and repeated limits.
- Run the [R4 restart scenarios](Governance/03-golden-resume-tests.md). Check a quorum above the limit, explicit cancellation before refill, a failed action, alias reuse and pending losers. Verify mixed lists exclude previously committed actions from a new group.
- Compare `!T?`, `!*T`, `*!T` and explicit unions. Test returning a failure, local recovery, successful absence and a panic bypassing `catch`.
- Compare `wait h` and `await h` for primitives, nested joins, races and selections. Restore a selection of pending requests, then collect a late success and an item failure in acceptance order.
- Verify that `catch return` exits the enclosing function with the original failure and never starts compensation. Restore a suspended fallback without starting it again.
- Compare `[a, b]`, `a and b` and `[a and b]` as handler results. Expect a warning for the two joins. Check a helper returning a join and a primitive returning a product. Test empty lists, repeated aliases, an `or` with a successful fallback and a mapped list with `concurrency(2)`.
- Exercise failed joins, shared winners, aliases, late successes and nested errors in the [restart scenarios](Governance/03-golden-resume-tests.md).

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
  Run the [R1 crash scenarios](Governance/03-golden-resume-tests.md#scenarios-and-checks)
  with immediate cancellation and with a suspension before cancellation.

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
