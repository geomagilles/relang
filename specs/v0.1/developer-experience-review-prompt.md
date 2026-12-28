# Review ReLang v0.1 for developer experience and language design

Act as an independent programming language designer with expertise in type
systems, compiler diagnostics and durable execution. Also take the perspective
of an application developer who has to ship, maintain and debug a workflow.
Review every ADR in `specs/v0.1/design-decisions.md`. Write the review in
English and leave the repository unchanged.

> If you were designing a modern language for durable workflows from scratch,
> which of these decisions would you keep, change, simplify or eliminate?
> What difference would each choice make to the person writing the workflow?

Give the most attention to **everyday developer experience** and **the quality
of the language design**. Use comparisons and independent challenges to test
your conclusions. Assess the writing of the ADRs separately.

## Review in three passes

The current record spans about 34,500 words and 74 ADRs. Work through every
batch below before delivering one consolidated review. Do not pause for approval
between batches or turn each batch into a separate report.

### Pass 1 — Map the decisions

Read the introduction, both indexes, revision notes, integration status and checklist.
Build a coverage table from the actual ADR headings and status lines. The
current baseline has 74 user-validated records, including the deferrals in
3c.3 and 11.2. The integration checklist identifies three unresolved
interactions. Adapt the table if the file has changed.

Evaluate the decisions together. For example, 10.1 uses nominal records
for domain values. Under 12.1, compare positional and named arguments
to both constructors and functions. Check whether the compiler warning
identifies possible swaps without conflating distinct nominal types.

### Pass 2 — Review small groups in depth

Read the full text of every ADR in the current group, including examples,
alternatives and consequences. Ranges include intervening headings in document
order. Use the four review dimensions below. Each ADR has one primary group.
Revisit dependencies as needed. The last column refers to the scenarios below.

| Batch | Primary ADRs | Count | Focus | Scenarios |
|---|---|---:|---|---|
| A | 1, 2, 3a, 3b–3b.4, 3c.1, 3c.3–3c.5 | 12 | Bindings, suspension, failure boundaries and finality | 2, 6 |
| B | 3c.2–3c.2.6, 10.5–10.6, 12.2 | 10 | Optional operations, numeric precision, conversions and parsing | 1 |
| C | 4.1–4.3, 4.7–4.8, 4.10–4.13, 7.1–7.2, 10.3–10.4 | 13 | Selection, identity, ordering and inferred types | 3, 4 |
| D | 4.4–4.6, 5.1–5.2, 6.1–6.2, 7.3, 13.2–13.3 | 10 | Ownership, explicit cancellation, causes and delivery | 3, 5, 6 |
| E | 8.1–8.5, 13.1 | 6 | Mapping, action dispatch, commitment, selection and runtime quotas | 4, 7 |
| F | 4.9, 4.9a, 9.1–9.3, 15.1–15.2 | 9 | Immediate traversals, captures, purity, control flow and diagnostics | 4, 7 |
| G | 10.1–10.2, 11.1–11.2, 12.1, 14.1–14.2, 15.3 | 8 | Domain modeling, refactoring, compatibility and debugging | 8, 9 |
| H | 6.3–6.8 | 6 | Explicit compensation, shared effects, failure preservation and recovery | 5, 6, 10 |

Consult only the relevant parts of the canonical specification, failure model,
grammar and guides in `specs/v0.1/` for each question. An intentional difference
from the draft matters when it creates a concrete developer problem. Label
assumptions and distinguish design walkthroughs from tests you actually ran.

After each batch, update a compact working table with the ADR ID, status,
developer task tested, provisional finding ID or “no material issue”, and any
dependency to verify. Retain the smallest reproducer and a source anchor for
each finding. Keep the table and evidence available across passes without
copying whole ADRs. If resuming after an interruption, check the source revision,
revisit changed records and continue from the first uncovered ADR.

### Pass 3 — Test interactions and reconcile findings

Revisit the original passages behind each material finding. Check whether a
later decision already resolves it. Trace at least these interactions end to end.

- A change from inline to spawned execution affects propagation, discarded
  outcomes, terminal state and available diagnostics (A, D, G).
- A heterogeneous race affects inferred types, branch identification,
  cancellation and late signal delivery (B, C, D).
- A `map` returning composite handles can queue several operations per
  input. Trace the distinct actions admitted by `concurrency`, the direct handles
  returned by `wait` and the effect of explicit cancellation before
  refill. Separate group limits from provider quotas (C, D, E, F).
- Compare the same helper in an immediate `map`, a deferred `earliest`
  predicate and a `compensateWith` handler. Check captured `var` reads,
  indirect suspension and the boundary of a named child (F, H).
- Move `catch return` between a nested `map` and a named helper. Check
  which function returns, which requests were already created and whether
  a suspended compensation resumes before the return completes (A, D, F).
- A failed join can have late successes. Trace their compensation through
  aliases, cancellation, failure aggregation and restart (A, C, D, G, H).

Merge findings with the same root cause, retaining all affected ADR references.
Resolve contradictory recommendations using the same developer task and
durability guarantees. Check the coverage table against the source headings.
If any record could not be assessed, identify it and explain the gap.

## 1. Developer experience

Start with what the developer wants to accomplish. For each representative task,
write the shortest clear solution you would recommend to a teammate. Show the
ordinary success path before adding failures, concurrency or recovery. Identify
where ReLang makes the task unusually easy as well as where it gets in the way.

Read the code from three perspectives.

- **Newcomer.** Given the snippet and visible signatures alone, what would a
  developer reasonably expect? What would they need to look up? Compare that
  expectation with the ADRs. Label predictions about users as hypotheses.
- **Everyday author.** How naturally does the code express the business intent?
  Look for repetitive checks, unnecessary names, punctuation, nesting and
  ceremony. Show where a shorter spelling improves clarity and where it hides
  a meaningful effect. Can the author discover the next operation in an editor?
- **Maintainer on call.** Six months later, can someone determine what ran,
  what is pending, who owns it and what will happen on resume? Can they safely
  extract a helper, add a type annotation or change a dependency without
  rereading distant code?

Evaluate readability aloud and in a diff. Test pairs of similar expressions
whose behavior differs materially. Explain which visual cue carries the
distinction. For recurring friction, show exactly what the developer must
write, remember or inspect each time. Consider both plain text and an editor
with LSP support. Where tooling could help, give the actual hint or diagnostic
you would want to see, its source location and the suggested correction.

## 2. Programming language design

For each important observation, identify the underlying language rule. State
the rule in one sentence, predict what it implies in a neighboring case and
check that prediction. Use minimal examples to expose exceptions.

| Area | Questions to investigate |
|---|---|
| Syntax and grammar | Can a reader and a parser agree on grouping, precedence and scope? Parenthesize ambiguous examples. Check postfix operators, trailing lambdas, line breaks and the two uses of `await`. |
| Types and inference | Derive the types of intermediate expressions, including optionals, unions, products and heterogeneous handles. Can an annotation, alias or helper change an operation's availability or meaning? |
| Effects and control flow | Trace evaluation order, short-circuiting, suspension, purity, early returns and panic. Which effects can a caller predict from a signature? Which require inspecting an implementation? |
| Orthogonality and composition | Do the same concepts behave consistently in isolation and in combination? Can a smaller set of primitives express the same workflows without sacrificing clarity or guarantees? |
| Concurrency and ownership | Compare the lifetime of a handle, its underlying work and its owner. Trace shared operands, cancellation through resolved composites and work surviving parent completion. |
| Durability | Identify what must be persisted to preserve observable behavior. Move a crash across a commit boundary and explain whether dispatch, ordering, identity or signal consumption changes. |
| Diagnostics and evolution | Which mistakes can the compiler explain locally? Which surface only at runtime? Would a future feature such as first-class functions or structured concurrency force a breaking reinterpretation of today's syntax? |

Separate an underspecified rule from a rule that is precise but surprising.
When proposing a change, show its impact on typing, evaluation, tooling and
recovery wherever relevant. Explain how existing idioms would migrate.

## 3. Comparative language design

Choose the closest precedents for the issues you find. Use this table as a
guide to comparison. Favor a few well-supported comparisons over a survey.

| Language | Lens |
|---|---|
| Go | Simplicity, explicit error handling, concurrency |
| Rust | Type safety, propagation, ownership and composability |
| Kotlin | Null safety, expressive APIs and suspension |
| Swift | Readable call sites, optionals and structured concurrency |
| TypeScript | Union narrowing, inference and discoverability |
| Python | Conciseness, accessibility and readability |
| Erlang and Elixir | Failure isolation, process lifetimes and supervision |

Compare the same developer task under equivalent assumptions. For each
precedent, explain what it buys, what it costs and which assumptions break
when execution can resume after a crash. Show how a borrowed idea would fit
ReLang. Cite primary language documentation for specific behavior. Familiarity
alone is weak evidence for adopting a feature.

## 4. Independent challenge

Treat accepted decisions as open to criticism. Reconstruct the strongest
reason for the current choice before challenging it. Look for individually
reasonable decisions that together make the language harder to learn or use.

For the highest-impact issues, compare keeping the current rule, making the
smallest effective correction and simplifying the design more radically.
Try removing a keyword, method, overload or special case. Show which concrete
program becomes easier and which capability or guarantee might be lost.
Apply the same criteria to all alternatives, including your preferred one.
Keep the existing choice if it performs best. Explain what evidence would
change your recommendation.

## Walk through these scenarios

Use the smallest useful ReLang snippets. For each, connect the developer's
intent to the inferred type, observable behavior and any surprising outcome.
Reuse examples across sections to avoid repetition.

1. Calculate an optional price, index a list and cast a payload. Compare
   `items[i]?.name` with `items?[i]?.name`. Contrast a skipped index on an absent list with an effectful right operand of `+?`.
2. Refactor an inline fallible helper into a spawned child. Compare `!T` with
   `T | Failure`. Trace `catch return`, a fallback expression, a handler block,
   postfix `!`, an ignored result and a child panic through the caller's
   return type. Compare a bound value in `catch default` with a call in
   `catch guestProfile()`. Check when the call starts and what happens if
   it fails or suspends.
3. Race a request against a deadline. Let the request fail first. Then race
   a receive against a timer with a signal queued behind the timer win.
   Crash before and after the commit. Compare immediate cancellation with
   cancellation after another suspension (2, 4.4).
4. Race two approvals against a deadline. Include a duplicate handle, a
   failed candidate and a case where the quorum becomes impossible. Compare
   `await tasks`, `await tasks.earliest()` and a filtered threshold. Inspect
   `wait` on the race and on `a or (b and (c or d))`. Let a predicate
   accept pending work. Crash before collecting outcomes, then fail one
   selected request. Contrast item failure with `wait race catch return`
   after total failure. Pass the handle through a helper first with
   `Awaitable<T, S>`, then with `*T`.
5. Share an operand across composites. Cancel an already resolved composite.
   Explain which other work could be affected and how to diagnose it.
6. Start a background notification. Compare successful and unsuccessful parent
   termination, including a crash before dispatch.
7. Map four inputs to `[a, b, a, c]`. Let B fail first, then C and A
   succeed. Compare `await tasks` with `await tasks.earliest(2)`. Identify
   the failed input, the repeated operation and the selected sources after
   a restart. Repeat with `tasks.concurrency(2)` configured before suspension.
   Trace a failure followed by a refill, then an immediate cancellation on
   reaching a threshold. Check a limit set after an unrelated wait.
   Repeat with overlapping groups on composites. Compare creation order,
   resolution order and input order, including a blocked older action.
   Compare a fresh request awaited in `map` with `await` on an existing
   input handle. Check when the next iteration starts, what survives a
   restart and which warning applies when a helper hides the suspension.
   Contrast `find` with `filter` when a match reserves stock. Compare an
   approval request created in `any` with an existing handle. Resume a
   suspended reducer and a sort key, then check ordered effects and ties.
8. Model order and payment identifiers, compare mixed numbers near the binary64
   precision boundary, then refactor a record and add a sealed alternative.
   Check which call sites and matches require changes. Reorder two fields
   of the same type and compare the diagnostics for positional and named calls.
9. Resume a suspended workflow after a deployment changes the compiled code or
   snapshot format. Explain what the operator can diagnose and which actions
   remain safe when a previously committed request is still outstanding.
10. Race `(flight and hotelA) or (flight and hotelB)` using the same flight
    handle. Let the losing hotel succeed late. Compare `compensateLosers()`
    with full compensation. Then fail a confirmation, compensate a list and
    fail two corrections out of order. Check the original failure, target IDs
    and recovery after a crash during a refund. Compare `catch return` with
    explicit compensation. Trace two handlers that each limit their own
    corrective actions and check which limits survive a restart. Compare
    a handler returning `[a, b]` with one returning `[a and b]`. Explain
    the warning and which late failures the caller can observe.

## Return a prioritized review

1. **Verdict.** Identify the strongest design choices and up to three changes
   that would most improve everyday development. Explain the common principle
   behind related findings.
2. **Findings.** Group by developer impact across all batches. Give each
   distinct issue a stable ID, severity, affected ADRs with their status,
   and precise source references. Include the developer's task, minimal code,
   plausible expectation, actual rule and practical consequence. Show a
   before/after example, the strongest objection to your remedy and why you
   still recommend it. Label the remedy as a language, diagnostic, tooling or
   documentation change. Clearly mark proposed syntax.
3. **Open questions and editorial issues.** Keep these separate from confirmed
   design problems. For editorial issues, suggest replacement wording that
   preserves the decision history and rationale.
4. **Coverage.** Map every ADR to findings, “no material issue” or an explicit
   gap. Group IDs sharing the same status and outcome. Report reviewed versus
   expected counts, including explicit deferrals and any new proposals.
   End with the single decision most worth revisiting first, if any, and a
   small developer task that would test the recommendation.

Keep the verdict under 200 words. Give full examples and trade-offs for the
most consequential findings. Summarize lower-impact issues in a table with
source references and concrete remedies. Reuse a single example when several
ADRs contribute to the same issue. Preserve all material findings without
repeating the batch notes or producing an individual summary for each ADR.

Rank by consequence, frequency and how hard a mistake is to detect or recover
from. Give priority to silent errors, lost work and unintended external effects.
Also surface small costs paid in nearly every workflow. Avoid unsupported
numerical scores, duplicate findings and feature proposals without a clear
developer benefit.
