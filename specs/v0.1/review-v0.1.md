# ReLang v0.1 specification review

**Disposition of the 30 original findings** — The revised draft addresses 29 findings. F20 remains withdrawn. All six original blockers have a written resolution. Runtime conformance and recovery performance still need independent validation.

The [original report at commit 36bab24](https://github.com/geomagilles/relang/blob/36bab240fa32a39653943235057e37a88b8ec523/specs/v0.1/review-v0.1.md) preserves the evidence and line references for the reviewed baseline. This follow-up tracks each decision against the current [canonical specification](relang-spec-v0.1-canonique.md), [failure model](relang-failures-proposal.md), [grammar](ReLangV01.g4) and [informative guides](README.md#reading-the-draft).

| Original severity | Addressed in draft | Withdrawn |
|---|---:|---:|
| Blocker | 6 | 0 |
| Major | 13 | 0 |
| Minor | 9 | 1 |
| Editorial | 1 | 0 |
| **Total** | **29** | **1** |

## Blockers

### F1 — Failure API drift

**Addressed.** [The failure declarations](relang-failures-proposal.md#2-core-types) define the variants in one place. The action guides match the failure directly and read `ActionFailed.actionError`. `FunctionFailed.cause` carries a single child failure. Composite failures use `meta.sourceId` and typed `awaitables()`. Compare the [HTTP example](action-http.md#error-handling) with the [updated runtime plan](Plan/Governance/01-runtime-contract.md).

### F2 — Recovery around external effects

**Addressed.** [Core §9](relang-spec-v0.1-canonique.md#9-checkpoint-and-delivery-rules) commits the intent and continuation before dispatch. It distinguishes an unsent operation, an uncertain request and a durable resolution. A lost acknowledgement permits another attempt only under the documented conditions. Otherwise the execution waits for reconciliation. [The payment scenario](relang-actions-proposal.md#93-idempotency-keys) explains why an ID alone cannot prevent a second charge.

### F3 — Grammar completeness

**Addressed.** [Core §10](relang-spec-v0.1-canonique.md#10-source-grammar) adopts an [executable ANTLR grammar](ReLangV01.g4) with separate program and statement entry points. [The test suite](../../relang-core/src/test/java/com/relang/spec/SpecificationGrammarTest.java) parses marked examples and checks syntax rejections. Contextual checks such as exhaustiveness still require a type checker.

### F4 — Sealed declarations

**Addressed.** [Core §4.5](relang-spec-v0.1-canonique.md#45-named-data) enumerates all members in one header, with each variant declared in the same module. The [types](relang-types-proposal.md#22-sealed-groups), [modules](relang-modules-proposal.md#9-sealed-types-across-modules) and failure examples use the same syntax.

### F5 — Signal delivery

**Addressed.** [Core §6.6](relang-spec-v0.1-canonique.md#66-signals) specifies the sender, execution and message IDs, qualified signal type, durable acknowledgement, deduplication, competing receives and FIFO ordering per channel. [Early approval](relang-signals-proposal.md#early-approval) covers a lost acknowledgement and recovery.

### F6 — Business outcomes

**Addressed.** [Payments](relang-actions-proposal.md#52-payment-outcomes) and [inventory](relang-actions-proposal.md#122-domain-and-infrastructure-outcomes) return expected domain outcomes as successful data. A processor outage follows the infrastructure failure path. The [canonical example](relang-spec-v0.1-canonique.md#11-short-canonical-example) distinguishes a receipt, a decline and a failure.

## Major findings

### F7 — Code compatibility

**Addressed.** [Core §3.4](relang-spec-v0.1-canonique.md#34-code-and-snapshot-compatibility) binds a version to a compiled module set. A changed build must be refused without explicit migration. [Deployment guidance](relang-execution-model.md#63-operating-across-deployments) describes restoring the matching build without launching a second execution.

### F8 — Pending status reads

**Addressed.** [Lifecycle §3](relang-lifecycle-proposal.md#3-ordering-reads-and-recovery) orders status reads against transitions and commits the observed value with its continuation. A recorded pending read survives a crash. A new read can observe later completion.

### F9 — Timeout handling

**Addressed.** The nine original timeout examples separate task success, timer success and aggregate failure. [Timers §3](relang-timers-proposal.md#3-race-work-against-time) documents a failure followed by a timer win and the case where both branches fail. [§4](relang-timers-proposal.md#4-same-type-races) tags a task returning a timestamp.

### F10 — Dynamic coordination

**Addressed.** The [batch example](relang-spec-v0.1-canonique.md#11-short-canonical-example) creates all handles first and awaits each in input order. [Collections §8](relang-collections-proposal.md#8-dynamic-batches) covers empty input and partial failures. [Loops §10.2](relang-loops-proposal.md#102-overlapping-independent-operations) correlates results with input indices. Fixed-size products remain separate.

### F11 — Interface notation and source syntax

**Addressed.** [Actions §2](relang-actions-proposal.md#2-source-and-binding-conventions) distinguishes external bindings from ReLang declarations. The five family guides use concrete source records and list notation. [HTTP options](action-http.md#options-type) have one declaration. User generics and methods on user records are outside v0.1.

### F12 — Precedence

**Addressed.** [Operators §11](relang-operators-proposal.md#11-precedence-table) and [Core §10](relang-spec-v0.1-canonique.md#10-source-grammar) group operators independently of operand types. Safe access binds before arithmetic. A trailing unwrap on an await operand applies to its result unless explicitly grouped inside the operand.

### F13 — Failure creation and propagation

**Addressed.** The runtime owns failure construction. [Failures §4.2](relang-failures-proposal.md#42-propagation-in-same-execution-) distinguishes forwarding an existing failure from creating `ValueFailed` for an absent unwrap or invalid conversion. [Optional success](relang-null-safety-proposal.md#37-unwrapping-an-await-result) survives the first unwrap of an await result.

### F14 — Union normalization

**Addressed.** [Types §4](relang-types-proposal.md#42-union-normalization) expands optionals, flattens nested unions, removes duplicate alternatives and defines order-independent type identity. A same-type winner carries no branch index. Use distinct result records to retain origin.

### F15 — Checkpoint eligibility

**Addressed.** [Core §4.6](relang-spec-v0.1-canonique.md#46-durability-and-transfer) distinguishes recursive data from execution-local handles. [The transfer example](relang-types-proposal.md#7-checkpoint-eligibility) shows why a list of handles can survive a wait but cannot be passed to a child.

### F16 — Maps

**Addressed.** [Collections §9](relang-collections-proposal.md#9-maps) covers contextual literals, string and integer keys, duplicate rejection, optional lookup and immutable updates. [Map equality](relang-equality-proposal.md#52-maps) is independent of insertion order.

### F17 — Cancellation and ownership

**Addressed.** [Core §6.7](relang-spec-v0.1-canonique.md#67-ownership-cancellation-and-observation) defines owner closure and best-effort cancellation. [Failures §4](relang-failures-proposal.md#4-propagation-semantics) distinguishes provider errors, runtime cancellation and child termination. A failed join can expose still-pending siblings and their eventual outcomes.

### F18 — Execution lifecycle

**Addressed.** [The host contract](relang-execution-model.md#10-execution-lifecycle-and-runtime-controls) covers start, signal, cancellation, inspection and resume. It distinguishes suspension from terminal outcomes and preserves the snapshot on refusal. Query handlers and wire protocols remain runtime-specific.

### F19 — Child identity and tooling

**Addressed.** [Execution §4.3](relang-execution-model.md#43-execution-id-idempotency) identifies a child by its parent and a persisted creation ordinal. [Debug and testing examples](relang-execution-model.md#11-debugging-and-testing) are explicitly tooling pseudocode.

## Minor and editorial findings

### F20 — Failure equality

**Withdrawn.** Unique IDs are compatible with structural equality. [Equality §12](relang-equality-proposal.md#12-failure-equality) explains how forwarded failures preserve metadata and independently created failures differ. This clarification preserves the existing rule.

### F21 — Cross-type equality

**Addressed.** [Equality §3.2](relang-equality-proposal.md#32-cross-type-comparison) widens direct mixed numeric operands, with an explicit precision caveat. Unrelated types are rejected. Values of one union compare by active alternative and value.

### F22 — Conversion results

**Addressed.** [Operators §8.1](relang-operators-proposal.md#81-type-conversion-as) classifies conversion pairs statically and gives separate rules for total, checked and unsupported conversions. The examples include fractional narrowing and record decoding.

### F23 — Overload resolution

**Addressed.** [Function calls](relang-functions.md#resolving-calls) bind positional, named and default arguments. Only library signatures may overload. Resolution uses static types and rejects ambiguity.

### F24 — Module declarations

**Addressed.** [Modules](relang-modules-proposal.md) defines source-root resolution, valid path segments, privacy, constants, aliases, re-exports and dependency boundaries. A negative grammar example checks an invalid path. Manifest syntax is outside the core.

### F25 — File extension

**Addressed.** [Modules §2](relang-modules-proposal.md#2-module-structure) and [Execution §8](relang-execution-model.md#8-file-structure) consistently use `.relang`.

### F26 — Library names

**Addressed.** [Collections](relang-collections-proposal.md#6-ordering) and [lambdas](relang-lambdas-proposal.md#75-ordering) use `sorted` and `sortedBy`. [Integer parsing](relang-primitives-proposal.md#21-int) returns `Int?`, including in the [shell guide](action-shell.md).

### F27 — Language and summary headings

**Addressed.** The [index](README.md) and eight formerly French profiles now use English. Recaps say “Summary”. Resume retains its recovery meaning.

### F28 — Purity

**Addressed.** [Core §5.1](relang-spec-v0.1-canonique.md#51-named-functions) defines closure over local data separately from effects. [Action constraints](relang-actions-proposal.md#13-action-constraints) no longer depend on an undefined purity classification.

### F29 — Mutable queue

**Addressed.** The [while example](relang-loops-proposal.md#32-example) advances a local index over an immutable list. No hidden mutation or queue primitive is needed.

### F30 — Section order

**Addressed.** [Core §3](relang-spec-v0.1-canonique.md#3-execution-model) now runs from §3.1 through §3.5 in order.

## Verification before a release

The written resolutions close the documentation findings. They do not establish runtime conformance.

1. Run the [marked example checks](README.md#checking-the-examples). Verify type errors separately as the implementation catches up.
2. Follow the [recovery test plan](Plan/Governance/03-golden-resume-tests.md). In particular, crash before dispatch, after provider acceptance and after durable resolution. Count physical attempts, provider effects and observed outcomes separately.
3. Restore a suspended approval under the original build and try a different version without migration. Check refusal, snapshot preservation and successful recovery on the original build.
4. Measure snapshot size, write latency and restore latency over 10,000 iterations with a 1 MB local. Vary live state independently of history length before making performance claims.
