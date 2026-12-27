# S5 - Awaitables v1 and Early Checkpoint/Resume

## Objective

Introduce the durable core early to validate snapshot/resume feasibility before distributed complexity is added.

The [Bytecode DSL interpreter](bytecode-dsl-migration.md) uses compiler-generated
sites to resume completed checkpoints. The snapshot, failure and crash tests
below apply to each release.

## Scope

IN:

- type `*T`.
- `await`.
- runtime awaitable table.
- local command accumulation and atomic submission at suspension or successful closure.
- one event and its resulting workflow state per transaction.
- resume from latest snapshot.

OUT:

- full distributed `spawn`.
- complete action families.
- any `and/or` coordination semantics and typing (`*A and *B`, `*A or *B`) (arrives in S6).

## Spec References

- `relang-spec-v0.1-canonique.md` (execution + checkpoints)
- `relang-execution-model.md`
- `relang-awaitables-proposal.md`

## Implementation Sequence

1. Define internal `AwaitableHandle`:
   - id,
   - createdAt,
   - status,
   - result/failure.
2. Implement type check rule `await : *T -> T | Failure` (single awaitable only in S5).
3. Queue commands locally. At suspension commit every command, including
   its identity, arguments and pending entry, with the continuation.
   Process one event at a time. Include any resumption through the next
   suspension or termination in the same [transaction](../relang-spec-v0.1-canonique.md#91-atomic-boundaries).
4. Define snapshot schema v1:
   - execution metadata,
   - serialized locals,
   - program counter,
   - awaitable table.
5. Implement snapshot persistence (chosen backend).
6. Implement resume:
   - reload snapshot,
   - restore variables,
   - continue at correct program counter.
7. Guarantee no re-execution of already-resolved effects.
8. Add testing tools:
   - inject crash after checkpoint N,
   - resume and verify same final result.

## Explicit Error Management and DevEx Tasks

1. Define S5 runtime diagnostics (`RL3xxx`) for:
   - invalid `await`,
   - corrupted/incomplete snapshot,
   - impossible resume.
2. Attach clear remediation to each resume error:
   - restart from valid checkpoint,
   - verify code/schema version.
3. Include minimal runtime context in errors:
   - executionId,
   - checkpoint id/index when available.
4. Add readable CLI/LSP rendering for resume failures:
   - code,
   - message,
   - help,
   - position/source when available.
5. Add golden error tests:
   - crash/resume with stable, non-regressing diagnostics.

## Deliverables

- Minimal operational durable runtime.
- Versioned snapshot format (v1).
- Crash/resume test harness.

## Mandatory Tests

- `await` suspends and resumes correctly (single awaitable / sequential chains only).
- Suspend each [immediate collection lambda](../design-decisions.md#adr-92--allow-effects-in-immediate-collection-lambdas) directly and in a helper. Restore the active position, bindings, partial result, accumulator or cached keys as applicable. Verify short-circuiting, stable ties and empty inputs.
- already resolved results are not replayed.
- locals and repeated references to one handle are restored exactly.
- crash before the first suspension commits causes no dispatch.
- crash after commit restores all submitted handles, including those outside the awaited expression.
- snapshot corruption is detected with clear diagnostics.

## Risks and Safeguards

Risk: trying to serialize non-serializable Truffle runtime objects.

Safeguard:

- strict separation between:
  - serializable language state,
  - ephemeral runtime objects reconstructed on resume.

Risk: behavior divergence after resume.

Safeguard:

- golden tests: "full run" vs "run with crash/resume".

## Definition of Done

- Stable demonstration of the full cycle:
  - start,
  - suspend/checkpoint,
  - crash,
  - resume,
  - complete.

## End-of-Sprint Governance Gate

Mandatory before closure:

- `spec-delta` report: `Governance/04-spec-delta-review.md`.
- Conformance matrix update (status for touched requirements).
- Open-risk validation (accepted/replanned/fixed).

## Additional S5 Gate (Golden Resume Tests)

- Set up the crash-injection harness.
- Create golden traces for simple and sequential chained `await` scenarios (no `and/or` coordination).
- Make CI fail on unexpected differences under the same controlled inputs and event order.
