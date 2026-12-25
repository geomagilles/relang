# ReLang v0.1 — Specification review

**Verdict — Keep the draft open.** All six original blockers still need work. The most consequential question is what a runtime may do after an external service accepts a request but before the runtime durably records its outcome. Two other blockers, F1 and F6, already have a normative answer. The examples need to follow it.

**Baseline** — Branch `specs` at `be28fe9`. The last commit changing the specification was `c6407f7`. This review covers the [README](README.md#L23-L77) and its 26 listed documents, including the tuple proposal and all five action families. The README gives normative status to the [canonical draft](relang-spec-v0.1-canonique.md) and [failure model](relang-failures-proposal.md). The other 24 documents are informative. References to `Plan/` give implementation context only.

This is a review of the written contract. It does not measure runtime behavior or claim that the current interpreter accepts or rejects a particular example. The findings below retain the original IDs and severity groups. Recommendations are proposals for closing the findings.

## 1. Reassessment of all 30 findings

| Original severity | Confirmed | Narrowed | Withdrawn | Total |
|---|---:|---:|---:|---:|
| Blocker | 4 | 2 | 0 | 6 |
| Major | 4 | 9 | 0 | 13 |
| Minor | 6 | 3 | 1 | 10 |
| Editorial | 1 | 0 | 0 | 1 |
| **Total** | **15** | **14** | **1** | **30** |

- **Confirmed** means the central defect remains reproducible in the text.
- **Narrowed** means the text covers part of the issue or the original conclusion went beyond the evidence. Each entry identifies the remaining work.
- **Withdrawn** means the alleged defect does not follow from the contract. F20 is the only such finding.

**29 findings still warrant action.** None of the 30 could be closed on the basis of a complete specification fix. The narrower assessments include corrections to the original review itself.

### What the current draft guarantees

ReLang makes durable orchestration explicit. Actions, timers and receives return handles (`*T`). An explicit `await` observes a success value or a `Failure`. Inline calls propagate the same failure, while a failed spawned child produces a `FunctionFailed` wrapper with a cause. The runtime keeps attempt diagnostics separate from the language value. See [Core §§5–7](relang-spec-v0.1-canonique.md#L98-L297) and [Failures §§4–5](relang-failures-proposal.md#L144-L307).

The design relies on serializable state, closed named functions, inline collection lambdas and runtime-managed retry policy. A snapshot restores the stack, locals, program counter and recorded awaitable results. The guarantee applies to **resolved effects recorded in restored state**. The draft also allows a fresh `now()` read to differ after recovery. Treat universal replay freedom, unrestricted code changes and constant-time recovery as unproven claims. See [Core §3](relang-spec-v0.1-canonique.md#L31-L68), [clock and checkpoints](relang-spec-v0.1-canonique.md#L299-L330) and the [execution comparison](relang-execution-model.md#L43-L82).

Three clarifications matter across the review.

- [Tuples §§2–6](relang-tuples-proposal.md#L20-L105) specifies `&`, left association, destructuring, structural equality and fixed-arity coordination. It leaves dynamic lists and union normalization open.
- [Core §6.2](relang-spec-v0.1-canonique.md#L144-L158) and [Operators §9.3](relang-operators-proposal.md#L301-L317) agree that `await e!` means `(await e)!`. Both spellings are valid.
- [Failures §3](relang-failures-proposal.md#L129-L140) requires validation of `actionType` against `actionError`. Changing the comment on `actionType` did not repair stale consumers.

Two related examples still need alignment during the editorial pass. [Execution §5.2](relang-execution-model.md#L255-L266) uses comma tuples despite the explicit `&` rule. [Execution §4.1](relang-execution-model.md#L194-L210) names `self.startedAt` where [Core §3.2](relang-spec-v0.1-canonique.md#L50-L59) names `self.createdAt`. If these timestamps denote different events, document both.

## 2. Blockers

### F1 — Failure API drift · Confirmed

[Core §7.1](relang-spec-v0.1-canonique.md#L184-L275) and [Failures §§2–3](relang-failures-proposal.md#L25-L140) agree. Match the variant directly, read `ActionFailed.actionError`, follow `FunctionFailed.cause` and inspect failed composites through `meta.sourceId` and typed helpers. [Failures §6.1](relang-failures-proposal.md#L320-L337) demonstrates the intended match.

The current corpus contains **15 references to `.kind` across nine documents**, including [Operators](relang-operators-proposal.md#L244-L248), [Signals](relang-signals-proposal.md#L77-L82), [Awaitables](relang-awaitables-proposal.md#L100-L173), [Actions](relang-actions-proposal.md#L246-L265) and all five family guides ([HTTP](action-http.md#L299-L300), [gRPC](action-grpc.md#L214-L215), [OpenAPI](action-openapi.md#L231-L232), [Shell](action-shell.md#L166-L167) and [Container](action-container.md#L204-L205)). There are **10 uses of `af.error` in seven documents**. Awaitables still names `AllFailed` and `causes`. The [README](README.md#L39-L43) also describes `causes`.

Align the examples with `OrFailed`, `AndFailed` and `actionError`. Clarify whether [`failure.id`](relang-spec-v0.1-canonique.md#L287-L292) abbreviates `failure.meta.id`. Update the [runtime plan](Plan/Governance/01-runtime-contract.md#L13-L20) and [S6](Plan/S6-failures-coordination-timers-signals.md#L29-L46) separately so implementation work does not reintroduce the old envelope.

### F2 — Crash recovery around external effects · Narrowed

[Core §§3.3–3.4](relang-spec-v0.1-canonique.md#L40-L68) allows deferred physical dispatch despite immediate logical startup. [Core §9](relang-spec-v0.1-canonique.md#L317-L330) requires checkpoints on unresolved awaits, observed status changes and before long suspension. The earlier review overlooked the latter two triggers. [Timers §2.2](relang-timers-proposal.md#L32-L39) also persists `fireAt` at creation.

Consider a charge that the provider accepts just before the worker crashes. Which durable record allows the next worker to learn whether the provider accepted it? The draft gives handles stable identities, but leaves the ordering of durable intent, physical dispatch, acknowledgement and durable resolution unspecified. **A duplicate charge is a possible outcome under some implementations. The text does not prove that one occurs.**

[Actions §9](relang-actions-proposal.md#L276-L305) promises reuse for equal explicit keys. [HTTP options](action-http.md#L191-L192) make the key optional. Specify both keyed and unkeyed behavior. A durable intent can identify an outstanding request. By itself it cannot tell whether a remote endpoint applied the request before the acknowledgement was lost.

Define recovery for each boundary, including retries, provider deduplication or reconciliation, and an unknown outcome when the runtime cannot establish success. State the corresponding guarantees for `spawn`, timers, receives and composite observations. Reconcile [Execution §2.2](relang-execution-model.md#L43-L58) and [§13](relang-execution-model.md#L562-L576) with its [warning about repeated work](relang-execution-model.md#L525-L538). Say whether work after the last durable state, including logging, may repeat.

### F3 — The published grammar cannot derive the canonical example · Confirmed

[Core §10](relang-spec-v0.1-canonique.md#L332-L384) is explicitly a minimal EBNF. Even at that scope it cannot express [§11](relang-spec-v0.1-canonique.md#L386-L403). `Type` has no `*Receipt` form, `TypeDecl` has no comma between fields, and ordinary calls such as `charge(order)` have no route from `Expr` through `CallExpr` except via `spawn`. The example declares `Receipt`. It does not construct a `Receipt` literal as the original review suggested.

The grammar defines 38 productions and references 12 undefined names, including `Pattern`, `BinaryExpr`, `MatchExpr` and `Annotation`. Some, such as `Ident`, could belong to a separate lexical specification. Record construction, inline lambdas, typed patterns and subjectless `match` also need coverage or explicit scope labels. Compare [Functions](relang-functions.md#L94-L103), [Lambdas](relang-lambdas-proposal.md#L80-L125) and [Conditionals](relang-conditionals-proposal.md#L124-L155).

Make the core example derivable first. Separate complete programs, fragments, signatures, pseudocode and intentionally invalid examples before adding parser checks. A blanket rule requiring every fenced block to compile would reject deliberate [negative examples](relang-functions.md#L105-L122).

### F4 — Sealed declaration syntax · Narrowed

There are two declaration styles and an incomplete grammar. [Core §7.1](relang-spec-v0.1-canonique.md#L186-L211) and [Failures §2.1](relang-failures-proposal.md#L27-L52) enumerate variants with `sealed type Failure = …`. [Types §2.2](relang-types-proposal.md#L41-L50) and [Conditionals §3.6](relang-conditionals-proposal.md#L256-L271) use `sealed Name` followed by subtype declarations. The [grammar](relang-spec-v0.1-canonique.md#L335-L345) admits the short header but lacks the `: Parent` clause used by both styles.

Choose one source form or distinguish model notation from user syntax. Specify how the compiler determines membership, including the [same-module restriction](relang-modules-proposal.md#L239-L263), and test exhaustive matches.

### F5 — Signal delivery · Confirmed

[Signals §§2–6](relang-signals-proposal.md#L25-L90) covers declaration, typed receipt, suspension and recovery. [Core §6.1](relang-spec-v0.1-canonique.md#L120-L142) identifies an incoming effect. Neither defines how an external sender addresses an execution, what happens to early or duplicate messages, how messages are ordered, or which of two pending receives consumes a message. The [S6 ticket](Plan/Tickets/tickets-detailles.md#L283-L292) covers durable reception only.

Document the sender contract, eligible payload types, delivery order, buffering, acknowledgement and consumption across recovery. An external runtime API could satisfy this requirement without adding a language keyword. Include an approval that arrives before the workflow reaches `receive<Approval>()`.

### F6 — Business outcomes in action examples · Confirmed

[Core §7.2](relang-spec-v0.1-canonique.md#L294-L297) and [Types §6](relang-types-proposal.md#L98-L105) put expected business outcomes in domain values. The informative [payments example](relang-actions-proposal.md#L127-L150) instead places `CardDeclined` and `InsufficientFunds` in `PaymentError`, which the family contract routes through `ActionFailed.actionError`. [Inventory](relang-actions-proposal.md#L375-L411) has a similar split for stock availability.

Keep the normative distinction. Show a declined payment as a `ChargeResult` variant and a transport failure as a `Failure`. Document where a provider-specific response is translated to a business outcome. The issue is in the example mapping. The two normative documents do not give opposing instructions.

## 3. Major findings

### F7 — Resuming under a different build · Narrowed

[Core §3.4](relang-spec-v0.1-canonique.md#L40-L48) already requires the same `codeVersion` by default and explicit migration on mismatch. [Failures §5.2](relang-failures-proposal.md#L310-L314) refers to compatibility policy. The [S7 plan](Plan/S7-spawn-distribue-versioning.md#L38-L44) calls for refusal until migration exists. [Execution §6](relang-execution-model.md#L283-L344) calls some source edits safe and sketches `@stateVersion` without explaining which edits change `codeVersion`.

Define how the runtime assigns and compares versions, what a refusal returns and how an operator can resume using the original code. Qualify the safe-edit examples. Migration details can be deferred if the refusal behavior is explicit.

### F8 — Polling pending handles after recovery · Narrowed

[Lifecycle §§3–6](relang-lifecycle-proposal.md#L31-L99) defines read-only polling, persists resolution state and branches on `isResolved()`. A read can be free of external side effects while still depending on timing. [Core §9](relang-spec-v0.1-canonique.md#L317-L330) checkpoints observed transitions, but does not state how a status read, branch and concurrent transition are ordered relative to recovery.

Specify whether a branch evaluated again after a crash can see a later resolution and what happens to any work it already initiated. Test a read of `false` followed by resolution and a crash. The scenario illustrates a potential divergence. Runtime testing would establish whether it occurs.

### F9 — Timeout examples swallow aggregate failure · Confirmed

[Failures §§4.5–4.6](relang-failures-proposal.md#L179-L203) makes `or` a **first-success** race. If the task fails and the timer later succeeds, the timer wins. If both fail, the result is `OrFailed`. A wildcard after the task-success arm also catches that failure. A timeout handler then reports an expiry that never occurred.

Nine examples have this problem. See [Timers](relang-timers-proposal.md#L62-L69), [Signals](relang-signals-proposal.md#L67-L72), [Awaitables](relang-awaitables-proposal.md#L138-L142), [Actions](relang-actions-proposal.md#L203-L209), [HTTP](action-http.md#L336-L340), [gRPC](action-grpc.md#L193-L197), [OpenAPI](action-openapi.md#L259-L263), [Shell](action-shell.md#L221-L225) and [Container](action-container.md#L232-L239).

For distinct success types, show the three outcomes explicitly.

```relang
match await (receive<Approval>() or timer(24h)) {
    a: Approval -> onApproval(a)
    ts: Timestamp -> onApprovalTimeout()
    f: Failure -> handleFailure(f)
}
```

This fragment handles aggregate failure. It cannot expose a losing task's earlier failure as the winner. If both successes have type `Timestamp`, the value alone cannot identify the winning branch (F14). Keep the [existing core decision](relang-spec-v0.1-canonique.md#L138-L142) to express timeouts by composition.

### F10 — Dynamic coordination · Narrowed

[Core §6.4](relang-spec-v0.1-canonique.md#L167-L182), [Tuples §5](relang-tuples-proposal.md#L82-L98) and [Failures §2.3](relang-failures-proposal.md#L107-L116) define typed products and tuple-shaped introspection. Four guides use a list form without specifying its contract. See [Loops](relang-loops-proposal.md#L343-L356), [Collections](relang-collections-proposal.md#L128-L138), [Actions](relang-actions-proposal.md#L365-L371) and [Lambdas](relang-lambdas-proposal.md#L314-L325).

A workflow can create handles first, then iterate and await each one to collect individual results. That makes partial success expressible without `settle`. Either demonstrate this pattern or specify list coordination, including empty input, ordering, cancellation, failure aggregation and dynamic introspection. Avoid promising one checkpoint for the entire batch given Core §9. The original `all`, `any` and `settle` APIs remain optional designs.

### F11 — API notation exceeds the core grammar · Confirmed

[Core §5](relang-spec-v0.1-canonique.md#L98-L118) limits `fn` to the top level. [HTTP](action-http.md#L84-L105) embeds methods and a generic `json<T>()` in a record. [gRPC](action-grpc.md#L152) uses `GrpcResponse<T>`, [OpenAPI](action-openapi.md#L35-L48) uses `any?`, [Shell](action-shell.md#L101-L118) and [Container](action-container.md#L98-L121) use `List<T>`, and [Functions](relang-functions.md#L66-L71) presents constrained user generics. The grammar also lacks [enums](action-grpc.md#L57) and [inline union bodies](action-http.md#L216-L229).

Classify each as source syntax, built-in signature notation or illustrative pseudocode. Normalize list notation to `[T]` in source examples. The [second HttpOptions block](action-http.md#L247-L260) explicitly elides other fields. Treat it as an excerpt and link it to a [complete declaration](action-http.md#L162-L193) containing those fields.

### F12 — Operator precedence · Narrowed

[Core §2](relang-spec-v0.1-canonique.md#L19-L29) requires a common precedence policy across operand types. The [precedence table](relang-operators-proposal.md#L346-L383) splits Boolean and awaitable forms across levels 13–16 and puts `?.` below arithmetic at level 17. The special [`await e!` rule](relang-operators-proposal.md#L301-L317) is, however, explicit and consistent with Core §6.2.

Give each token a type-independent position, group safe navigation with access and state the postfix exception beside the table. Check grouping for `a?.b + c`, `a and b or c`, `await t1 or t2` and `await f()!`.

### F13 — Failure creation, propagation and unwrapping · Confirmed

[Functions §2.4](relang-functions.md#L172-L182) constructs `Failure("invalid number")`. [Null safety §§3.7 and 5](relang-null-safety-proposal.md#L86-L129) uses `raise Failure { error: GenericError … }`. [Failures §6.3](relang-failures-proposal.md#L358-L376) uses `raise f` for an existing failure. The [eight variants](relang-failures-proposal.md#L27-L95) provide no general constructor of those shapes. Core §10 lacks `raise`. [Conditionals](relang-conditionals-proposal.md#L353-L362) says unwrapping `none` raises a failure without identifying the variant.

Distinguish forwarding an existing failure from creating one. Document what optional unwrap and failed conversions produce. Either specify user construction with valid metadata or rewrite examples using supported domain values and propagation. A ninth variant is one design option.

### F14 — Union normalization and winner identity · Confirmed

[Core §4](relang-spec-v0.1-canonique.md#L70-L96) defines `T?` as `T | none`. [Conditionals](relang-conditionals-proposal.md#L273-L298) and [Equality](relang-equality-proposal.md#L295-L306) show matching and comparison. They leave the status of `A | A`, reordered alternatives, nested unions and `T? | Failure` unclear. The tuple rules describe products.

Define normalized types, exhaustiveness and whether branch origin survives `or`. A [race between HTTP requests](relang-actions-proposal.md#L356-L363) can return a useful response without exposing which endpoint won. Show how callers who need the source can distinguish it, for example by tagging branch results.

### F15 — Checkpoint eligibility and handle transfer · Narrowed

[Execution §2.4](relang-execution-model.md#L70-L82) already captures pending awaitables as references. [Core §3.2](relang-spec-v0.1-canonique.md#L50-L59) persists their table. [Types §7](relang-types-proposal.md#L109-L117), [Primitives §8](relang-primitives-proposal.md#L167-L173), [Collections §9](relang-collections-proposal.md#L142-L150) and [Tuples §6](relang-tuples-proposal.md#L101-L105) constrain stored values.

The remaining gap is a checkable rule for composite values, handle references and execution boundaries. Explain when `[*T]` can be restored locally, whether a handle can cross `spawn`, and what the compiler rejects. Distinguish storing language state from serializing host runtime objects, as the [S5 plan](Plan/S5-awaitables-checkpoint-resume.md#L88-L101) anticipates.

### F16 — Map construction and operations · Narrowed

[Core §4.3](relang-spec-v0.1-canonique.md#L81-L83) and [MapType](relang-spec-v0.1-canonique.md#L377-L383) give the type syntax. [Operators §7.2](relang-operators-proposal.md#L171-L177) shows `map["key"]`. [Shell](action-shell.md#L101-L138) uses `Map<String, String>?` for `env` and shows an object literal like the [Json example](relang-primitives-proposal.md#L108-L115).

Define how a literal acquires its type, admissible keys, duplicate and missing keys, lookup result type, immutable updates and equality. The examples suggest overlap with `Json`. A syntax collision is not inevitable if context determines the type.

### F17 — Cancellation and ownership · Narrowed

[Core §6.4](relang-spec-v0.1-canonique.md#L174-L182) already specifies best-effort loser cancellation. [Failures §4.6](relang-failures-proposal.md#L194-L203) permits eager cancellation while requiring complete outcomes. [Actions §10](relang-actions-proposal.md#L309-L340) shows `cancel`, `shield` and family `Cancelled`, while [Failures §2.1](relang-failures-proposal.md#L61-L67) gives `ActionCanceled` a `CancellationReason` without defining that type.

Explain how provider cancellation differs from runtime cancellation, when sibling outcomes become inspectable, and what happens to unawaited work on completion, failure and cancellation. [Execution §9.2](relang-execution-model.md#L444-L449) permits a child to outlive its parent. That alone establishes no default parent-close policy.

### F18 — Execution lifecycle and external controls · Narrowed

[Execution §8.2](relang-execution-model.md#L399-L408) sketches `runtime.start`. [Failures §4.8](relang-failures-proposal.md#L212-L217) specifies `Failed(Failure)` at the root. [Lifecycle §2](relang-lifecycle-proposal.md#L19-L27) describes individual awaitables. [Execution §11.1](relang-execution-model.md#L475-L483) sketches debugger inspection.

Specify the execution states and transitions observable by a client, including suspension, completion, cancellation and refused resume. State which operations for starting, signaling, canceling and inspecting executions are portable in v0.1 and which are runtime-specific. A full query API can be deferred.

### F19 — Child identity and tooling examples · Narrowed

[Execution §4.3](relang-execution-model.md#L232-L234) still contains a TODO about deterministic child IDs. [§11](relang-execution-model.md#L475-L519) is in an informative guide, and `replayFrom` is explicitly debug-only. Debugging from a snapshot does not conflict with production resume semantics.

Resolve the child-ID requirement alongside F2 or explicitly defer it. Mark the testing DSL and debugger fragments as tooling examples so readers and example validators can distinguish them from source programs. This is a smaller issue than its original major rating suggests.

## 4. Minor and editorial findings

### F20 — Failure equality and unique IDs · Withdrawn

[Equality §12](relang-equality-proposal.md#L331-L345) compares all envelope fields and nested causes. [Failures §2.4](relang-failures-proposal.md#L118-L125) makes `meta.id` globally unique. These rules are compatible. Two independent failures can have the same error details and compare unequal because their IDs differ. An [inline-propagated failure](relang-failures-proposal.md#L153-L165) retains the same ID and payload and can compare equal to the original.

The example logs a Boolean and never promises `true`. Showing both cases would help readers. There is no reason to exclude metadata from equality or introduce a deduplication rule to close this finding.

### F21 — Cross-type equality · Confirmed

[Equality §3.2](relang-equality-proposal.md#L63-L79) gives `false` for `42 == 42.0` and `42 == "42"`. [§7.2](relang-equality-proposal.md#L216-L228) rejects distinct record types at compile time. Different policies for these categories could be deliberate. The sharper conflict is [Operators §3](relang-operators-proposal.md#L68-L82), which includes `==` and allows mixed numeric comparisons via widening.

State whether widening applies to equality or only ordering. Give the expected result or diagnostic for each of the above pairs, distinct records and different variants of one union. Align [the rationale](relang-equality-proposal.md#L395-L406) with the decision.

### F22 — Result type of `as` · Confirmed

[Operators §8.1](relang-operators-proposal.md#L198-L214) gives `x as T` both `T` and `T | Failure`. [Primitives §2](relang-primitives-proposal.md#L46-L56) requires an explicit cast for numeric narrowing without specifying its result type. Define a compile-time classification for source and target pairs, including `Float` to `Int` and `Json` to a record. Give examples of impossible conversions and align the failure path with F13.

### F23 — Overload resolution · Narrowed

[Timers](relang-timers-proposal.md#L9-L14), [HTTP](action-http.md#L125-L144) and [Container](action-container.md#L95-L103) list several signatures per operation. [Functions §2.3](relang-functions.md#L73-L110) already provides defaults and named arguments, which can explain some arity variations. Two `container.run` signatures with two arguments still differ by the second argument's type.

State whether these are privileged built-ins or general overloads. If user overloads are allowed, define applicable candidates, ambiguity diagnostics and interactions with defaults and names. The [operator overloading exclusion](relang-spec-v0.1-canonique.md#L405-L411) concerns a different feature.

### F24 — Module declarations and resolution · Narrowed

[Modules §§2–4](relang-modules-proposal.md#L19-L132) describes path-derived names, public defaults, `private`, `const` and aliases. [§6](relang-modules-proposal.md#L166-L191) illustrates a manifest and `http-client`. [§11](relang-modules-proposal.md#L298-L326) explains re-exports. These features have informative descriptions. [Core §5.3](relang-spec-v0.1-canonique.md#L114-L118) and [§10](relang-spec-v0.1-canonique.md#L332-L345) omit much of the syntax, including individual import aliases, and leaves `ModuleRef` undefined.

Define the source root, accepted module references, manifest scope and supported modifiers. A hyphenated package name needs a rule before its legality can be judged. Remove the [duplicated function bullet](relang-modules-proposal.md#L85-L91) and reconcile the [bare import](relang-execution-model.md#L410-L419) with `import … from …`.

### F25 — File extension · Confirmed

[Modules §2.1](relang-modules-proposal.md#L21-L40) uses `.relang`. [Execution §8.1](relang-execution-model.md#L376-L389) shows `orders.rl`. Choose the documented extension and say whether the other spelling is accepted. This finding concerns the examples, independent of what a particular launcher accepts.

### F26 — Library names · Confirmed

[Collections §6](relang-collections-proposal.md#L97-L108) uses `sort` and `sortBy`. Lambdas uses [`sorted`](relang-lambdas-proposal.md#L120-L123) and [`sortedBy`](relang-lambdas-proposal.md#L242-L247). [Functions](relang-functions.md#L179-L181) uses `Int.parse`, while [Shell](action-shell.md#L155-L159) uses `parseInt`. Publish one set of names or explicitly document aliases, return types and failure behavior.

### F27 — Language and summary headings · Confirmed

The [README](README.md#L3-L43) and eight informative profiles still contain substantial French text. Each of the eight ends with a numbered `Resume` heading used for a summary. See [Awaitables](relang-awaitables-proposal.md#L191), [Collections](relang-collections-proposal.md#L154), [Lifecycle](relang-lifecycle-proposal.md#L121), [Primitives](relang-primitives-proposal.md#L177), [Signals](relang-signals-proposal.md#L94), [Timers](relang-timers-proposal.md#L113), [Types](relang-types-proposal.md#L130) and [Variables](relang-variables-proposal.md#L145).

Translate those nine files in accordance with the [repository language rule](../../AGENTS.md#L12-L15). Use `Summary` for recaps and preserve `Resume` where it describes recovery, such as [Core §3.3](relang-spec-v0.1-canonique.md#L61-L68).

### F28 — Purity constraint · Confirmed

[Actions §13.1](relang-actions-proposal.md#L416-L430) prohibits calling actions from pure functions. [Core §5.1](relang-spec-v0.1-canonique.md#L98-L107) defines closed functions, which restrict variable access. A closed function can still initiate an effect, as [`charge`](relang-spec-v0.1-canonique.md#L392-L394) does. Define how purity is declared or inferred, including indirect calls, or remove the unenforceable restriction.

### F29 — Mutable queue example · Narrowed

[Loops §3.2](relang-loops-proposal.md#L99-L107) relies on `dequeue()` changing a queue in place. [Collections §1](relang-collections-proposal.md#L7-L16) specifies immutable lists. The queue is never identified as a list, so the example does not directly contradict list semantics. It depends on an unexplained mutable abstraction. Use an index with [local reassignment](relang-variables-proposal.md#L34-L50) or an explicit queue action with documented effects.

### F30 — Section order · Confirmed

[Core §3](relang-spec-v0.1-canonique.md#L31-L68) still reads 3.1, 3.4, 3.2, 3.3. Move §3.4 after §3.3 and preserve existing section numbers. This is editorial.

## 5. Developer scenarios to check before freezing v0.1

The [README use cases](README.md#L23-L31) give practical acceptance criteria. These scenarios test the boundary between the language and its runtime.

| Scenario | What the draft supports | What a reader still needs |
|---|---|---|
| A payment followed by human approval | A typed action, `receive<Approval>()` and a timer | Show a decline, an uncertain charge after a crash, an early approval, a timer win and an aggregate failure separately (F1, F2, F5, F6, F9). |
| A batch of 500 orders with three failures | Eager creation and individual `await` operations | Show how to retain 497 successes and correlate three failures with inputs. Describe cancellation and empty batches if using list coordination (F10, F17). |
| A deployment while orders await approval | Same-version resume and refusal on an unmigrated mismatch | Identify the compatible build, expose the refusal, and document how to resume the parked execution (F7, F15, F18). |

For the batch case, a starting point is to create every handle before entering the loop. This illustrative fragment leaves reporting to application functions.

```relang
let tasks = orders.map { order -> spawn fulfilOne(order) }
for (index & task) in tasks.enumerate() {
    match await task {
        result: FulfilResult -> recordSuccess(index, result)
        f: Failure -> recordFailure(index, f)
    }
}
```

This observes results in input order. A slow early item can delay reporting later results. The loop keeps `await` outside the lambda, consistent with [Lambdas §8.5](relang-lambdas-proposal.md#L314-L325) and [Collections §7](relang-collections-proposal.md#L112-L125). It does not imply a single checkpoint or a new built-in operation.

## 6. Ten priorities for the next revision

| Priority | Change | Evidence of completion |
|---|---|---|
| 1 | Align failure and business examples (F1, F6, F13). | One payment walkthrough distinguishes a decline from an action failure and shows propagation through inline and spawned calls. |
| 2 | Define recovery at effect boundaries (F2, F8). | A table records what survives each crash point, what may be retried and which observations may change. |
| 3 | Complete the signal contract (F5). | A sender and receiver agree on addressing, early delivery, competing receives and recovery. |
| 4 | Repair timeout examples (F9, F14). | All nine examples handle aggregate failure. One example explains a same-type race. |
| 5 | Document dynamic batches (F10). | A worked example preserves partial results and defines behavior for an empty batch. |
| 6 | Align grammar and type syntax (F3, F4, F11, F12). | The canonical program and failure declarations have a documented derivation. Negative examples have expected diagnostics. |
| 7 | Specify version and snapshot compatibility (F7, F15). | A compatibility table covers exact match, mismatch, missing migrator and unsupported captured values. |
| 8 | Define ownership and lifecycle (F17–F19). | The guide distinguishes execution state, handle state, cancellation and debug-only operations. |
| 9 | Make runtime policy discoverable. | [Core §12](relang-spec-v0.1-canonique.md#L405-L417) and [Actions §7.2](relang-actions-proposal.md#L212-L223) explain how to find the effective retry policy. A configuration example or editor hover would help. |
| 10 | Finish the type and editorial pass (F16, F21–F30). | Map, conversion, equality, module and naming examples agree. Summaries are in English. |

## 7. Proposed freeze checklist

- [ ] Resolve F1–F6 against both normative documents. Align the informative examples and update downstream planning references.
- [ ] For F7–F19, specify the behavior or record a scoped deferral in the README. Remove examples that depend on a deferred feature unless clearly labeled as future work.
- [ ] Check F21–F30 against the revised examples. F20 requires no change to equality semantics.
- [ ] Classify examples by purpose. Parse complete positive examples, provide context for fragments, check expected failures separately and exclude tooling sketches from language conformance tests.
- [ ] Link a short first-workflow tutorial from the README. Demonstrate `await`, propagation, a domain result, a timeout and a child failure.
- [ ] Run the recovery experiment below before promising cross-build portability or a particular recovery cost.

## 8. Verdict and recovery experiment

The core design gives developers explicit suspension, typed results and a portable failure model. **The draft still leaves enough room for two implementations to disagree about a charge after a crash, an early approval or a suspended execution after deployment.** Resolve those observable behaviors before freezing the language.

Use a loop with an awaited HTTP operation and a controllable test service. Give each logical request a stable identifier and count physical attempts, service-side effects and results observed by the workflow separately.

1. Stop a worker before dispatch, after the test service accepts a request but before acknowledgement, and after the result is durable. Restore in a fresh process. Repeat with and without provider deduplication. Use a test endpoint that records a state change so duplicate effects are visible.
2. Repeat a pending-status read around a resolution. Compare the chosen branch, restored locals, pending handles and timer deadline with an uninterrupted run.
3. Resume under the original build and then under a different `codeVersion` without a migrator. Verify refusal in the second case. For an unrelated source edit, record whether the version changed before interpreting the result.
4. Measure snapshot size, write latency and restore latency over 10,000 iterations with a 1 MB local. Vary live state separately from completed history to test the cost claim in [Execution §2.3](relang-execution-model.md#L60-L68).

These are proposed checks. The review establishes what the documents currently promise and where the promises stop.
