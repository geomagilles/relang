# Dependency simulations

These checks describe the revised plan. They do not assert execution of future programs.
For each row, start with the verified 000 behavior and only the transitive prerequisites
named in the [tracker](../../../ROADMAP.md). Test the proposed change against the last column.
Rows 056–058 stop at their unanswered design questions.

## Workflow walkthroughs

| Workflow | Earliest integrated check | Trace and restart assertion |
| --- | --- | --- |
| Pure calculation | 008 for a named calculation, 018 for sealed input | Invoke a named function with a default and a local running total. Match a variant. Verify the result and an empty command list. Reject a missing arm before execution. |
| Human approval | 041 | Accept a duplicate ID once. Commit a receive and deadline. Deliver either event first. Restore one winner and apply withdrawal before the next match. Distinguish decline, expiry and aggregate failure. |
| Payment | 037 for domain outcomes, 038 for uncertain delivery | Commit the charge intent and policy. A decline completes as data. Lose a response after a send. Reconcile the original ID, hold the winner until safe and count actual provider effects. |
| Batch HTTP | 048, extended in 049–051 | Queue four inputs under a cap of three. Fail B before A. D may start while A is pending. A repeated alias yields two outcomes from one effect. Check the empty input and restart at refill. |
| Distributed order | 042, deadline subset in 043 | Commit a named child, lose the creation acknowledgement and recover by parent plus ordinal. Preserve the child cause or result. A prior deadline remains final. Late external effects depend on 058. |
| Booking compensation | 052–055 | Register private leaves, share a flight, then fail or lose one branch. Protect the winning path. Recover a sent refund by its ID and preserve both failures if two corrections fail. Keep 056–057 unresolved combinations excluded. |
| Crash during a request | 011 for transaction boundaries, 038 for uncertain sends, 041 and 048 for interactions | Before commit publish nothing. After commit reuse the exact operation. Hold a timer winner behind two missing replies. Buffer a signal, defer refill, clear the final ID and run the caller before matching or admitting anything else. |

The earliest integrated check assumes the listed feature set. For independent rows such as
014 (safe arithmetic), compare both valid orders with unrelated data features. A row number
alone grants no prerequisite. Check the ordinary first-eligible order and reversed priority
among eligible rows. In either order 059 can complete without 056–058, while 060 cannot.

Retain 038 before 041. The external signal service must already know how to buffer an
accepted message behind an uncertain operation before its first release. Reversing
the order would delay unrelated actions and children behind the full signal service.
A conditional test only after both features would leave a gap at first use.

The new edge from 005 to 002 gives accepted Float slots a migration syntax. The
checks for 006 also exercise that rule. 016 uses imported names and normalized
types from 009 and 015. The comparison at 022 requires 023, which already depends
on 013 and 015. The latter cannot depend on the complete cast implementation.
The graph omits redundant direct edges. In particular 008 reaches 002 via 007,
and 031 reaches 023 through failure equality.

### PR #34 follow-up · 2026-12-27

The original 036 prerequisites allowed collection immediately after 032, before
source cancellation in 033. The [revised plan](../../../versions/036-positional-await/plan.md)
requires both. Withdraw unsent `a` explicitly, then restore and collect two canceled
aliases and the result of `b`. The case works before or after 034 and 035 remove implicit
sibling cancellation.

## Before and after each increment

| ID | Starting boundary | Proposed capability | Counterexample or regression check |
| --- | --- | --- | --- |
| 001 | A number followed by m can end two statements | Read one duration token and preserve intended statement separation | Bound m returns 7 on the original build. Check the migrated spelling and printed units. |
| 002 | Loose separators and unchecked absence | Admit proven Int conversions and check required slots | Preserve a rounded Float and original Int. Repair 1__0 and preserve ranges. |
| 003 | A bare dollar can be literal | Parse interpolation to end of input | Escape existing dollar text. Restore the earlier prefix once. |
| 004 | Only fatal errors reach some adapters | Report exact ranges and nonfatal diagnostics | Cross a CRLF and an emoji. Reject a stale preferred edit. |
| 005 | Parameters require types but widening is implicit | Bind required slots, reject numeric coercion and warn on repeated positional types | Omit a leading default. Reject an Int for a Float slot. Suspend in a later default. |
| 006 | Local let accepts reassignment | Make mutation explicit | Reassigned var stays quiet. An unchanged var warns and runs. |
| 007 | Only ranges drive for loops | Iterate lists and distinguish block values from statements | Resume a repeated element. A final declaration now yields unit. |
| 008 | The launcher starts scripts | Invoke a module entry with arguments | Build beside the input safely, then move and execute the binary. |
| 009 | One module owns local names | Resolve and bundle imports with qualified sites | Restore two private helpers with identical names in different files. |
| 010 | Saved inputs have separate loader checks | Verify exact builds before any dispatch | Change a binding alone. Reject without invoking the handler. |
| 011 | Worker reads and creations can commit early | Publish one transaction per event | Interrupt A waking a caller that queues C while B waits. Count sends. |
| 012 | A result can end runner delivery | Retain eligible intents under a closed owner | Check archived suppress-on-close programs before enabling delivery. |
| 013 | Strict arithmetic can mix types and wrap | Require like operands and commit immutable panic on overflow | Reject mixed division statically. Suppress further sends on overflow. |
| 014 | Only strict operations exist | Parse and guard arithmetic locally | Absence still evaluates the other operand exactly once. |
| 015 | Aliases are absent and products are flat | Preserve optional and nested shapes | Check a right-nested tuple and a nonoptional slot after restore. |
| 023 | No typed narrowing operation | Check strict and safe numeric conversions | Save the rounded result and original Int. Contrast a fractional operand with an unsupported pair. |
| 016 | Brace initializers and existing record declarations | Construct with calls and extract with bindings | Migrate by name. Resume a supplied field then a default. Reject a lambda on a record. |
| 017 | Family closure is implicit | Enumerate the complete sealed family | Reject a new member from another module. |
| 018 | A missing arm can fail at runtime | Check coverage and whole-value narrowing | Reject record patterns even in products. Run the subject once. |
| 019 | A typed none comparison fails | Guard optional values through a branch | Invalidate a presence proof after a write. |
| 020 | Lists lack general positional access | Read strict and safe indices and slices | Resume inside a bound even when the receiver is absent. |
| 021 | Braces are context sensitive | Resolve maps, JSON and ambiguous match blocks | An object with explicit keys needs no parentheses. Escape dollar keys. |
| 022 | Direct numeric comparisons can mix types | Compare only like numeric types and structural peers | Reject mixed comparisons at 2⁵³. Compare union alternatives by tag. |
| 024 | JSON fields lack a typed decoder | Decode into a declared record | Report the failing path without a payload. Safe failure yields none. |
| 025 | Some hosts reject direct handles | Enforce recursive transfer rules | Reject empty handle collections and inactive alternatives. |
| 026 | Legacy values can lack sources or causes | Bind real runtime failures and classify root outcomes | Remove ValueFailed, save causes, isolate the temporary sibling reason. |
| 027 | Await binds too tightly for a trailing handler | Add fallible types and lazy catch | Separate parser controls from executable typed Boolean fallbacks. |
| 028 | A default cannot bind the cause or exit early | Return the same failure or recover in a handler | Restart inside the selected backup without dispatching it twice. |
| 029 | Bang can propagate failure | Limit postfix bang to optional forcing | Recheck grouping on both sides of await. |
| 030 | Suspension is implicit and opaque to editors | Infer effects through recursive components | Change an imported helper and refresh hints. |
| 031 | Legacy shapes are tied to the original binding | Track explicit and hidden source types | Identity survives widening. A cast cannot restore hidden information. |
| 032 | Only payload observation is available | Select the original handle before collecting | Compare repeated wait and await on an absent payload. |
| 033 | The host owns explicit cancellation | Withdraw pending work from source | Separate never-sent B from B with a success queued. |
| 034 | Failure cancels pending siblings | Keep the join decision independent of sibling lifetime | Wake the saved graph from a leaf reply and preserve a shared receive. |
| 035 | A race can cancel a losing receive automatically | Keep a recorded winner and all other operands live | Compare immediate withdrawal with a caller suspended elsewhere. |
| 036 | List collection needs a loop | Collect positional outcomes directly | Two IDs produce three positions and no duplicated effect. |
| 037 | Host helpers expose untyped effects | Link a typed local provider and save its policy | A and B remain distinct. Delivering B later never creates another attempt. |
| 040 | Only the worker drives timers | Deliver clock and timer events through the runner | Keep the original deadline and one terminal result after restart. |
| 038 | Replayable providers mask unsafe repetition | Reconcile uncertain attempts | One remaining uncertain ID holds a recorded timer winner. |
| 039 | Local bindings are application specific | Drive the chosen HTTP fixture | Distinguish a status error from a mapped business refusal. |
| 041 | Local matching lacks a durable sender contract | Accept and deduplicate external messages | Queue a message during uncertainty. Withdraw before matching. |
| 042 | Calls share the current execution | Create one isolated child by identity | Crash between creation and reporting. Recover the same child. |
| 043 | A child report alone can settle the call | Order cancellation, deadline and report | Keep effectful deadline paths gated until 058. |
| 044 | Replayable randomness has no confirmed public signature | Persist counter positions for the chosen binding | Re-read a captured value without drawing again. |
| 045 | Predicates cover a subset of immediate callbacks | Map sequentially with shared mutable bindings | Restore a partially built prefix and skip later inputs after a return. |
| 046 | Existing searches restrict direct waits | Filter or stop at the decisive element | Observe skipped work and absence of false serialization warnings. |
| 047 | No resumed fold or key cache | Restore accumulators and stable sort keys | Do not recompute the first key after a later wait. |
| 048 | All requests are eligible together | Limit admission independently of list creation | Defer a freed slot while reconciliation holds a ready caller. |
| 049 | Only a single group is supported | Reserve all groups together | Admit A and C before B, then restore both B reservations. |
| 050 | Await keeps every position | Select an exact count of distinct successes | Check zero, pending, impossibility and caller cancellation before refill. |
| 051 | Only successes count | Select from a deterministic snapshot | A read cannot activate the predicate. A decided join still suspends for pending selection data. |
| 052 | No explicit corrective operation | Correct one registered primitive | Test unsent, pending, late and failed corrections under stable IDs. |
| 053 | One registration is actionable | Walk the shared graph once | Request cancellation together, correct late successes, then restore two failures in forward order. |
| 054 | Full compensation includes winners | Protect direct and nested ordinary winners | A shared flight survives loser-only compensation. |
| 055 | One handler returns one corrective handle | Observe all declared corrective handles | Keep two errors for a shared forward ID in list order. |
| 056 | Overlapping registrations excluded | Requires a decision on composite and member eligibility | Do not assume the order or number of corrections. |
| 057 | Winning selections excluded from loser-only calls | Requires a decision on protected membership | Resolve empty, pending and impossible selections explicitly. |
| 058 | Deadline paths with possible external effects excluded | Requires a decision on late-effect responsibility | The timeout remains final whatever the reconciliation policy. |
| 059 | Temporary source forms still exist | Finish the single-dialect migration | Require replacements, archived replay and a pinned source corpus. |
| 060 | Individual evidence may concern different builds | Qualify a single release candidate | Reject incomplete decisions, unsupported required hosts and stale evidence. |
