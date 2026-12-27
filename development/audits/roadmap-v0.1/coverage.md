# Specification coverage at 16e6f85

The [target register](../../COMPLIANCE.md#target-coverage) links the 37 numbered
subsections plus §§1, 2, 11 and 12, the grammar and the failure model. All 70 validated
decisions have a primary review reference. The 16 governance IDs retain their historical
assessment. These counts measure references. They cannot establish semantic completeness.

## Source inventory

The reviewed [tree](https://github.com/geomagilles/relang/tree/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/) contains 60 files.
Read precedence from its [index](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/README.md#reading-the-draft).
The figures below group the inventory by use in this audit. Review depth varies.
The complete normative texts received a separate read against the planned behavior.
For the other files, reviewers used topic-specific sections, examples and counterexamples.
No claim of a line-by-line proof for the entire tree is made.

| Files | Count | Treatment |
| --- | ---: | --- |
| Index, canonical specification, ReLangV01.g4, failure model | 4 | Index establishes authority. The other three govern acceptance. Recheck the production parser and typed execution independently. |
| design-decisions, review-v0.1, developer-experience-review-prompt | 3 | Decision mapping, scenario extraction, historical conflicts and tooling prompts. The three pending proposals retain the current fallback rules. |
| Types, primitives, variables, tuples, collections, null safety, operators, equality, conditionals, loops, functions, lambdas, modules | 13 | Language reviewer checked migration examples. Guide-only date arithmetic, contextual JSON arrays and extra collection conveniences need an explicit scope decision before being promised. |
| Execution model, lifecycle, awaitables, timers, signals, actions | 6 | Check ordering, identity, side effects, diagnostics and the illustrative random signature against the normative contracts. |
| HTTP, gRPC, OpenAPI, shell, container | 5 | Local HTTP and payments exercise typed actions. The full HTTP client, code generators, production integrations and operational hardening remain separate scope. No claims about real providers. |
| Plan index, S1–S11 and bytecode migration | 13 | Identify gaps in test and delivery plans. Historical AST milestones have been superseded. Preserve the Bytecode DSL interpreter. |
| Governance 01–10, conformance CSV and S5/S6 deltas | 13 | Contract, reviewed RFC requirements, traces, warning quality, diagnostics and compatibility. Historical statuses cannot prove current conformance. |
| Tickets index, detailed tickets and ticket CSV | 3 | Check for unowned behavior. The [roadmap](../../ROADMAP.md) remains the sole tracker. |

## Syntax and invariants

| Source | Where to test the boundary |
| --- | --- |
| [Grammar](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/ReLangV01.g4) entries and tokens | 001–003 own numeric, byte and interpolation boundaries. 005–009 cover declarations, parameters, defaults, block and line rules, module lookup and visibility. Compare the pinned harness in 059. |
| Types, bindings and patterns | 015–019 cover grouping, aliases, optionality, list bindings, nominal constructors and exhaustiveness. 021 resolves object vs block. 027 and 031 extend the type algebra to failure and source contracts. |
| Expressions and suffixes | 007, 013–014 and 019–024 cover ranges, arithmetic, coalescing, casts and safe access. 027–032 cover handler and prefix grouping. 034–035 check Boolean vs handle operators. 041–042 own receive and spawn. 045–055 check immediate, predicate and corrective callbacks. |
| [Failure invariants](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-failures-proposal.md#24-invariants-normative) 1–5 | 026 validates metadata, cause count, source order, acyclicity and equality, 028 forwarding, 034–035 direct operands, 042 parent-side wrappers. Check the execution ID, optional function name and parent ID independently of report retention. |
| Invariants 6–9 | 042–043 link panic records and distinguish cancellation from timeout. 033–035 retire implicit cancellation. 052–055 check nonempty ordered errors and repeated forward IDs. 010, 026 and 037 validate decoding, compatibility, actual family fields and host ingress. |
| Decisions awaiting clarification | ADR 10.2 retains widening for now, 11.2 leaves named field patterns outside match and 12.1 retains braces. 056–058 cover the separate open questions about compensation and late child effects. |

## Recovery and decision scenarios

The first number column refers to **one-based data rows** in the [62 decision examples](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/design-decisions.md#L4155-L4216).
The second uses **source line numbers** in the [55 golden recovery scenarios](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/Plan/Governance/03-golden-resume-tests.md#L23-L77).
Ranges include both endpoints. These tables overlap. Keep the two source identifiers when
one fixture serves both. This is a proposed test assignment at the audit date.
The listed IDs identify the increment to supply each case, with full replay in 060.

| Increment | Decision rows | Golden lines | Assertion |
| --- | --- | --- | --- |
| 011 | — | 23–24 | Restore chained calls and aliases. Publish both queued commands only at the first real suspension. |
| 010 | — | 66–67 | Reject a changed semantic version, binding or unsupported format before dispatch. Repeat with missing nested metadata in 026 and actual bindings at 037. |
| 018 | 29 | — | Recompile after adding a variant. Require the precise missing arm and preserve group coverage. |
| 024 | 30 | — | Strict nested conversion gives the failing path without the raw input. Optional conversion yields absence. |
| 027 | 33, 40 | — | Keep default an ordinary binding. Distinguish a failed attempt from a successful absence in a fallback chain. |
| 028 | 32, 34, 41 | 31 | Preserve optional success and failure identity. Resume inside the chosen handler without recreating either request. Repeat row 41 with an uncertain primary in 038. |
| 029 | 44 | — | Test optional navigation and the former await-bang spelling through syntax and typing independently. |
| 031 | — | 55 | Retain an earlier pending observation while a fresh read can see resolution. |
| 032 | 43 | — | Preserve prefix order and reject the removed cast spelling before regrouping. |
| 033 | 61 | 69 | Retain eligible notification intents at successful closure. Repeat with uncertain delivery at 038 and an unused registration at 052. |
| 034 | — | 56 | Commit the first failure and its cause. Leave the other join operand inspectable. |
| 035 | 3, 9, 28 | 45–46, 57 | Keep nested direct handles and distinctive source contracts. Forward the same aggregate through both observation forms. |
| 038 | — | 70, 72–74, 77 | Compare guaranteed deduplication, delayed effects, provider invalidation and two unresolved IDs with a ready continuation. |
| 040 | — | 40 | Preserve primitive and composite identity through annotated aliases, including two distinct timer races. |
| 041 | 1 | 58–60, 75 | Accept before acknowledgement. Match one message. Crash around caller withdrawal and defer all matches for a blocked ready caller. |
| 042 | 42, 62 | 63, 65 | Distinguish local panic, child wrapper, termination and nested successful data. Reject incompatible child state. |
| 043 | 58 | 62, 64 | Serialize child creation, effective cancellation and deadline, including an independently visible late outcome. |
| 045 | 17, 20, 35, 37 | 25–26, 30 | Restore active invocation and enclosing writes. Test repeated positions, nested returns and helper boundaries. |
| 046 | 21–22 | 28 | Compare stopping predicates with filter. Check skipped effects and returns across nested traversals. |
| 047 | 23 | 27, 29, 71 | Restore accumulators and cached keys. A key can queue an effect before a crash without publishing it. |
| 048 | 11–12, 15–16, 18–19, 36 | 49, 52, 54, 76 | Restore one cap, queued losers, aliases and abandoned work. Count creation separately from admission. Exercise a child per row. |
| 049 | 13 | 50 | Restore all reservations for an overlapping member together. Reverse configuration order. |
| 050 | 5, 7–8, 10, 14, 31 | 42–44, 51, 53, 61 | Check zero, impossibility, retained positions, widened sources, overlapping groups, five successes under three slots and withdrawal before refill. |
| 051 | 2, 4, 6, 24, 27 | 41, 47–48 | Activate on a wait or actual submission. Revisit false results after a captured change. Restore pending acceptances before reverse collection. |
| 052 | 25–26, 39, 45, 56, 60 | 32, 68 | Split row 25 between the predicate control at 051 and the handler at 052. Check local accumulators, capture lifetime, forbidden control transfer and duplicate registration. Reconcile one corrective send by ID. |
| 053 | 38, 46, 53, 55, 59 | 35 | Test compensation in an early traversal exit, late successes, independent handlers and explicit sequencing. |
| 054 | 51–52, 57 | 33, 36 | Preserve shared winners, check the losing join and reject invalid receivers before effects. |
| 055 | 47–50, 54 | 34, 37–39 | Compare lists with a fail-fast correction, preserve every selected error and keep per-handler limits separate. |

Record input fixture, affected hosts, boundary, expected command IDs and count, delivery order,
attempts, external effects, observations, saved state and terminal result. Compare an uninterrupted
trace to crashes on both sides of the affected commit. Normalize independently assigned IDs only
between independent executions. Preserve exact identities across restoration of the same execution.
A missing case or skipped host requires an explicit disposition. The scenarios above have not been
run against a future v0.1 implementation.
