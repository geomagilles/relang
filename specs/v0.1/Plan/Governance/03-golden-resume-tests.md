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
| S5 | Queue two commands and await only the first handle | Crash before the wait commits and verify zero sends. After commit restore both commands and the wait for the first. Reading status before the wait submits neither command. |
| S5 | [Sequential mapping](../../design-decisions.md#adr-91--allow-ordered-effects-and-suspension-in-map) | Suspend at the second input directly in `map`, then repeat inside a helper. Crash and restore the active expression, locals and completed prefix. Never create the third request before the second invocation returns. |
| S5 | [Shared accumulator](../../design-decisions.md#adr-91b--share-enclosing-bindings-with-inline-map) | Suspend on the second amount after adding 60. Restore the same enclosing binding and prefix. Add 30 and 50 once each, then check both the list and the final total. Repeat with an inner declaration shadowing the accumulator. |
| S5 | [Immediate collection lambdas](../../design-decisions.md#adr-92--allow-effects-in-immediate-collection-lambdas) | Suspend in a direct wait and repeat through a helper. Restore `filter`'s accepted prefix and `reduce`'s accumulator. With empty input, skip all bodies and return the initial accumulator for `reduce`. |
| S5 | Short-circuiting search | Crash before the decisive result. On resume, stop `find`, `any` and `all` at that position. Skip creation of later requests inside the body. Preserve existing requests created before traversal. |
| S5 | Suspending `sortedBy` key | Restore earlier keys and the active selector. Preserve logical effects once per position, including on an already sorted input. Check stable ties and no selector calls during comparisons. |
| S6 | [Return through nested mappings](../../design-decisions.md#adr-91a--let-return-in-map-exit-the-enclosing-function) | Suspend in the inner body, restore and resolve the request as a failure. Compare `catch return` and `catch { f -> return f }`. Preserve the same failure and skip remaining inputs in both traversals. Repeat with a named helper to verify that its own return resumes its caller. |
| S6 | A primary fails and the fallback suspends | Resume `await a catch await b catch return` with one logical backup. Preserve the backup failure on propagation. A successful `none` skips the backup. |
| S6 | A restored registration reached through a widened alias | Keep one handler and its original input type. Reject another registration if provable, otherwise panic before replacement. Repeat the compensation call separately and reuse the recorded corrections. |
| S6 | Loser-only compensation after recovery | Restore the `or` decision before checking eligibility. A dynamically supplied primitive or pending race panics before targeting work. A failed race has no protected winner. |
| S6 | Two corrections for one charge fail | Restore the call ID and both errors in declared order. Each entry names the same charge. Both corrective source IDs, the aggregate source and the original source remain distinct. |
| S6 | A failed join with two pending registered siblings | Crash at compensation entry. Restore both cancellation requests atomically. One sibling succeeds late. Correct it before the other fails, then return the original `AndFailed`. Compare with plain `catch return` in an inline helper. |
| S6 | `(flight and hotelA) or (flight and hotelB)` | Restore A's winning path. Protect the shared flight during `compensateLosers()`. A full call later reuses B's correction and includes the flight. |
| S6 | Two corrections fail in reverse completion order | Preserve `CompensationFailed.original` and report errors in source order. Repeat with aliases and separate calls. Verify cancellation timing and nested errors. |
| S6 | One handler returns `[flight, hotel]` | Fail hotel, crash, then fail flight. Restore the same handles and report both failures in list order with the same forward ID. Compare with `[flight and hotel]`, which preserves only the join’s `AndFailed`. A late failure cannot change that result. |
| S6 | Two successful bookings with the [handler in ADR 6.7](../../design-decisions.md#adr-67--compensate-in-parallel-and-sequence-calls-explicitly) | Limit forward dispatch to one, then compensate both together. With capacity available, admit two corrective actions per booking. Restart with four active actions. Releasing one slot admits the third action of that booking only. |
| S6 | A timer and a race of timers both have type `*Timestamp` | Restore a timer, an annotated alias and the race. Check that `id`, `createdAt` and `==` give the same answers through every alias and that two separate races differ. |
| S6 | [Approval quorum against a timer](../../design-decisions.md#adr-411--compose-temporal-selections-with-earliest) | Crash after one approval. Restore the acceptance and predicate captures. Deliver a second approval or fire the timer first. Preserve the chosen IDs after recovery and late events. Repeat with two rejections and one pending input. The timer can still win until the last review resolves. |
| S6 | `await [a, a, b]` alongside `earliest()` and `earliest(1)` | B fails first. The full selection commits `none` immediately. Restart, then let A succeed. Expect `[valueA]` and sources `[a]` for the single match and `[valueA, valueA, failureB]` for the positional wait. Restore aliases without sending another request. |
| S6 | `[a or b, c or d].earliest(2)` | Crash after A wins. A C win selects the two original races in left-to-right order. Waiting on each race yields A and C respectively. In a separate run, failures of C and D yield `none` for values and sources, with `OrFailed` on the right race. Late successes cannot replace either decision. |
| S6 | Two successes required from three inputs without a predicate | Fail B and cancel C effectively. Restore successful `none` while A is still pending. Repeat with cancellation requested but C succeeding, then let A succeed and expect `[c, a]` as sources. |
| S6 | `a or (b and (c or d))` | Commit C, then A, then B. Preserve `a` across restart. Repeat with C then B before A and restore the join handle. Waiting on that join returns B and the inner race. A failed outer race yields its `OrFailed`. |
| S6 | `wait race catch return` and `await (wait race) catch return` | Fail both operands. Restore the original failure, metadata and causes. Skip later statements. Compare with storing `wait race` before propagation. |
| S6 | Reevaluate a captured approval | Alice approves before compliance. Crash before clearance. On clearance accept Alice exactly once and keep her position through a second restart. Decide `none` if the last pass falls short. |
| S6 | `wait tasks.earliest(2) { not it.isResolved() }` | Commit pending A and B, then crash during collection. Fail B before A succeeds. Restore `[a, b]` and collect `[valueA, failureB]`. The outer handler must stay idle. |
| S6 | [R4 races](../../design-decisions.md#adr-83--refill-slots-after-evaluating-the-wait) with three slots | Under the example schedule crash before and after each refill. Restore at most three admitted action IDs, the same winners and both pending losers. A duplicate result never frees a second slot. |
| S6 | [Overlapping groups](../../design-decisions.md#adr-85--validate-and-combine-dispatch-limits) on `[b, a]` and `[b, c]` with one slot each | Create A, B and C in order. Admit A and C. After A settles, B holds no slot. Crash before and after C settles. Restore B with both slots or neither. Duplicate delivery of C's result cannot admit B again. |
| S6 | Cycle of `or`, `and` and `earliest(1)` from ADR 8.5 | Recover after A1 wins both selections. Preserve both sources. A2 and A3 still run in creation order for the pending join. Repeat with the caller awaiting only the race and canceling it before refill. A2 is withdrawn and its join fails. |
| S6 | Four existing requests with three slots and `tasks.map { await it catch fallback }` | Fail B while waiting on A. Admit D and crash. Restore index 0 without evaluating B's fallback. Once A succeeds, use the saved failure for B exactly once and proceed to C. |
| S6 | Eight fresh requests, three slots, `earliest(5)` | Supply five consecutive successes. Refill after the first four while the workflow stays suspended. An immediate `tasks.cancel()` prevents sending the eighth and requests cancellation of the two remaining active actions. Repeat after a crash, on impossibility and on a deadline win. |
| S6 | `[a, b, a, c].concurrency(2)` | With A and B admitted, let B fail and admit C. Reuse A's slot and outcome across aliases. Restore four positional outcomes. |
| S6 | Pending status read followed by a transition | The original branch uses the committed read. A new read sees the committed transition. |
| S6 | A failed join | Preserve `AndFailed.meta.sourceId` and `cause`, pending siblings and their eventual outcomes through the original handles. |
| S6 | A failed race and a late success in a separate race | All failures yield `OrFailed` with causes in source order. A later success wins over an earlier failure. |
| S6 | Timer and early signal | Restore absolute deadlines and consume each accepted signal ID at most once, even after a lost acknowledgement. |
| S6 | Two buffered approvals A then B | At the first suspension register both operands of `receive<Approval>() and receive<Approval>()`. Crash after A commits. Restore both handles, the left resolved and the right pending. Expect `(A & B)` and two distinct consumption records. |
| S6 | [R1 dispatch example](../../design-decisions.md#adr-44--separate-selection-from-cancellation) with both events queued | Process express cancellation first. Crash before the call to `expressDriver.cancel()`, after the call before commit, and after commit. In every run only the standard receive gets Alice, exactly once. Repeat with an intervening suspension before cancellation and deliver Alice to the still eligible express receive. |
| S6 | Two buffered approvals and `await waits.earliest(1)` followed by `waits.cancel()` | Deliver A, withdraw the second receive and restore the same winner across restart. A fresh receive gets B. Omit cancellation and check that the original second receive gets B instead. |
| S7 | Cancellation before child creation | Crash on both sides of the cancellation commit. Exclude stale creators and resolve exactly once with `FunctionCanceled` sourced from the spawn. Repeat with uncertain creation, a running child and a prior `FunctionTimedOut`. |
| S7 | Spawn recovery and cancellation | Reattach to one child. Preserve `FunctionFailed.cause` and distinguish child cancellation and child panic from child failure. |
| S7 | Spawn deadline races delivery of child success | Commit the timeout first and crash before sending cancellation. Restore `FunctionTimedOut`, deliver the cancellation request and retain any late child success only in the child's own state. Reverse the order and verify the parent keeps the success. |
| S7 | Return a failure, propagate it with `catch return` or return a list containing it | Restore root and child terminal states. Both direct failure paths yield `Failed(f)` and a waiting parent gets `FunctionFailed` with the original cause. The list yields `Completed([f])` and a successful parent handle. Verify the inline caller can inspect a returned failure. |
| S7 | Change only the language semantics or a linked action signature | Reject the changed build before dispatch. Separately test unsupported old and new snapshot formats and a missing source in a nested failure. Preserve the original state in every refusal. |
| S7 | Wrong compiled version | Refuse resume without changing the saved state. Recover under the original build. |
| S8 | A crash after refund dispatch but before recording a reply | Reconcile under the same corrective identity. An unresolved send blocks workflow code. Never create a fresh refund via an alias. |
| S8 | Successful closure before and after sending a notification | Keep eligible committed work and required bindings. Honor earlier cancellation and deadlines. Reconcile an uncertain send without reopening the owner or running a registered handler. |
| S8 | Provider accepts a request before the worker records its reply | Repeat with and without provider deduplication. Reconcile or suspend when another attempt could duplicate a non-repeatable effect. |
| S8 | Effectful `sortedBy` on three orders with equal keys on two orders | Crash after queuing the second audit command and verify zero sends. At the next suspension commit all three commands in input order. Expect one key per position, no selector calls during comparisons and stable ordering of ties. |
| S8 | Delayed charge with two attempts allowed, no deduplication and no permission to repeat | Hold the first request in transit across takeover and a negative provider lookup. Expect `Suspended(OutcomeUnknown)` and zero resends. Release it and reconcile. Count one attempt, one charge and one observed result. Repeat with a stale worker paused before sending. |
| S8 | Earlier charge invalidated by provider | Confirm no prior effect and durably invalidate the original attempt before a permitted retry. Release the delayed original. Expect its rejection, two attempts, one charge and one observed result. |
| S8 | A charge in `Suspended(OutcomeUnknown)` loses a race to a timer | Crash after committing the timer win. Restore its timestamp and keep the handler blocked despite a resume request. Reconcile a late receipt and observe the original timestamp. Repeat with host cancellation before reconciliation and verify the owner stays closed with no handler call. |
| S8 | A timer wins against a receive while an unrelated charge needs reconciliation | Queue a signal after the win. Preserve it across restart. Once the charge settles, let the timeout branch withdraw the receive before matching the queued signal to a fresh receive. |
| S8 | Limited group with a lost reply | Reconcile or retry under the same reservations. A cancellation request alone frees no slot. After successful parent closure the remaining work still respects the cap. |
| S8 | Two uncertain requests and an already resolved join | Reconcile only the first and confirm workflow code remains suspended. Prove non-execution of the other request and invalidate all its attempts after the budget expires. Commit the terminal family failure without redispatch, clear the final blocking ID and observe the saved join result. |

For every scenario, compare lifecycle transitions, return values and failure
variants. Check ID references within each execution and stability across
its restart. Independent executions can have different IDs and timestamps.

## Deliverables

- A crash injection harness with controlled provider behavior.
- Versioned traces covering the scenarios supported at each stage.
- A CI report that flags violated invariants and unexpected differences.
