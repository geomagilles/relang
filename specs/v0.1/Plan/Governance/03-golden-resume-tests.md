# Golden resume tests (required from S5)

Compare an uninterrupted run with a run restored in a fresh worker. Use
controlled clocks, responses and event schedules when the expected results
must match. For nondeterministic schedules, compare the invariants below
and allow the outcomes permitted by the specification.

## Procedure

1. Run the scenario to completion under the selected schedule.
2. Repeat with a forced crash at each relevant boundary. Record the last
   committed state and any effects observed by the provider.
3. Restart from durable storage with the original build and reconcile pending
   work according to the [execution model](../../relang-execution-model.md).
4. Compare the observed outcomes to the expected results for that boundary.
   Use separate counters for physical attempts, effects on the provider and
   resolutions consumed by the workflow.

## Scenarios and checks

| Stage | Scenario | Required observations |
|---|---|---|
| S5 | Simple or chained awaits | Restore locals, continuation and handle aliases. Never dispatch before durable creation or reissue a durably resolved operation. |
| S6 | Pending status read followed by a transition | The original branch uses the committed read. A new read sees the committed transition. |
| S6 | A failed join | Preserve `AndFailed.meta.sourceId`, pending siblings and their eventual outcomes via `awaitables()` in source order. |
| S6 | A failed race and a late success in a separate race | All failures yield `OrFailed`. A later success wins over an earlier failure. |
| S6 | Timer and early signal | Restore absolute deadlines and consume each accepted signal ID at most once, even after a lost acknowledgement. |
| S7 | Spawn recovery and cancellation | Reattach to one child. Preserve `FunctionFailed.cause` and distinguish child cancellation from child failure. |
| S7 | Wrong compiled version | Refuse resume without changing the saved state. Recover under the original build. |
| S8 | Provider accepts a request before the worker records its reply | Repeat with and without provider deduplication. Reconcile or suspend when another attempt could duplicate a non-repeatable effect. |

For every scenario, compare lifecycle transitions, return values and failure
variants. Check ID references within each execution and stability across
its restart. Independent executions can have different IDs and timestamps.

## Deliverables

- A crash injection harness with controlled provider behavior.
- Versioned traces covering the scenarios supported at each stage.
- A CI report that flags violated invariants and unexpected differences.
