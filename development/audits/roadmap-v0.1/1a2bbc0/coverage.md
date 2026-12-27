# Specification coverage at 1a2bbc0

The [target register](../../../COMPLIANCE.md#target-coverage) links the 37 numbered
subsections plus §§1, 2, 11 and 12, the grammar and the failure model. All 73 validated
decisions have a primary review reference. The 16 governance IDs retain their historical
assessment. These counts measure references. They cannot establish semantic completeness.

## Source inventory

The reviewed [tree](https://github.com/geomagilles/relang/tree/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/) contains 60 files.
Read precedence from its [index](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/README.md#reading-the-draft).
The figures below group the inventory by use in this audit. Review depth varies.
The complete normative texts received a separate read against the planned behavior.
For the other files, reviewers used topic-specific sections, examples and counterexamples.
No claim of a line-by-line proof for the entire tree is made.

| Files | Count | Treatment |
| --- | ---: | --- |
| Index, canonical specification, ReLangV01.g4, failure model | 4 | Index establishes authority. The other three govern acceptance. Recheck the production parser and typed execution independently. |
| design-decisions, review-v0.1, developer-experience-review-prompt | 3 | Decision mapping, scenario extraction, historical conflicts and tooling prompts. ADRs 10.2, 11.2 and 12.1 are resolved. Use the canonical rules if a guide or old ticket disagrees. |
| Types, primitives, variables, tuples, collections, null safety, operators, equality, conditionals, loops, functions, lambdas, modules | 13 | Language reviewer checked migration examples. Guide-only date arithmetic, contextual JSON arrays and extra collection conveniences need an explicit scope decision before being promised. |
| Execution model, lifecycle, awaitables, timers, signals, actions | 6 | Check ordering, identity, side effects, diagnostics and the illustrative random signature against the normative contracts. |
| HTTP, gRPC, OpenAPI, shell, container | 5 | Local HTTP and payments exercise typed actions. The full HTTP client, code generators, production integrations and operational hardening remain separate scope. No claims about real providers. |
| Plan index, S1–S11 and bytecode migration | 13 | Identify gaps in test and delivery plans. Historical AST milestones have been superseded. Preserve the Bytecode DSL interpreter. |
| Governance 01–10, conformance CSV and S5/S6 deltas | 13 | Contract, reviewed RFC requirements, traces, warning quality, diagnostics and compatibility. Historical statuses cannot prove current conformance. |
| Tickets index, detailed tickets and ticket CSV | 3 | Check for unowned behavior. The [roadmap](../../../ROADMAP.md) remains the sole tracker. |

## Syntax and invariants

| Source | Where to test the boundary |
| --- | --- |
| [Grammar](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/ReLangV01.g4) entries and tokens | 001–003 own numeric, byte and interpolation boundaries. 005–009 cover declarations, parameters, defaults, block and line rules, module lookup and visibility. Compare the pinned harness in 059. |
| Types, bindings and patterns | 015–019 cover grouping, aliases, optionality, list bindings, nominal constructors and exhaustiveness. 021 resolves object vs block. 027 and 031 extend the type algebra to failure and source contracts. |
| Expressions and suffixes | 007, 013–014 and 019–024 cover ranges, arithmetic, coalescing, casts and safe access. 027–032 cover handler and prefix grouping. 034–035 check Boolean vs handle operators. 041–042 own receive and spawn. 045–055 check immediate, predicate and corrective callbacks. |
| [Failure invariants](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-failures-proposal.md#24-invariants-normative) 1–5 | 026 validates metadata, cause count, source order, acyclicity and equality, 028 forwarding, 034–035 direct operands, 042 parent-side wrappers. Check the execution ID, optional function name and parent ID independently of report retention. |
| Invariants 6–9 | 042–043 link panic records and distinguish cancellation from timeout. 033–035 retire implicit cancellation. 052–055 check nonempty ordered errors and repeated forward IDs. 010, 026 and 037 validate decoding, compatibility, actual family fields and host ingress. |
| Decisions since the previous audit | 002 introduces an explicit numeric conversion. 005, 013–014 and 022 enforce numeric restrictions. 016 uses constructor calls. 018 rejects field patterns. 056–058 cover the separate open questions about compensation and late child effects. |

## Grammar checks by production

Exercise the following boundaries on the production parser. The [pinned grammar](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/ReLangV01.g4)
is the reference for 059. Assert the tree or tokens independently of the typed result.

| Productions | Checks at introduction and migration |
| --- | --- |
| `program`, `statements`, `interpolation` | 003, 008, 059. Full consumption in each mode. An invalid expression cannot pass through a valid prefix. |
| `declaration`, `importSpec`, `importItem`, `path`, `constant` | 008–009. Reject script statements, private imports and non-scalar constants. Exercise renaming and re-export. |
| `typeDecl`, `sealedDecl`, `signalDecl`, `fields`, `field` | 015–017, 041. Alias versus nominal type, field defaults, no field constructor on a group. Keep declaration braces. |
| `function`, `param`, `arguments`, `argument` | 005, 016, 037, 042. Check sparse defaults, positional prefix, duplicate slots, warning ranges and restart in a default. |
| `typeRef`, `productType`, `typeAtom` | 015, 027, 031. Validate prefix, optional and product precedence, arity and source hiding. |
| `block`, `statement`, `returnStmt`, `RETURN` | 007, 027–028. Test newlines, adjacent statements, lexical exits and unit results. |
| `binding`, `pattern`, `arm`, `conditionArm`, `branch` | 015–018, 021. Keep record bindings in loops and arm bodies. Reject field patterns and distinguish block from object. |
| `expr`, `prefixExpr`, `catchClause`, `handler`, `AWAIT`, `WAIT`, `CATCH` | 027–032. Check nested catch order, wait versus await, suspended branch and same-line return restrictions. |
| `coalesce`, `disjunction`, `conjunction`, `testExpr`, `equality`, `comparison` | 018–019, 022, 034–035. Assert precedence and Boolean short circuit versus eager handle composition. |
| `range`, `sum`, `product`, `cast`, `unary`, `REMOVED_CAST` | 002, 007, 013–014, 020, 023. Check range boundaries, safe and strict operator grouping, numeric conversion, leading minus and removed cast spelling. |
| `postfix`, `primary`, `suffix`, `entry` | 016, 019–021, 029, 041–042. Test ordinary construction, same-line indexes, quoted keys, product grouping, unwrap, receive and spawn. |
| `lambda`, `lambdaParam` | 016, 045–055. Check trailing braces before resolving the target, parameter types, deferred captures and forbidden exits. |
| `literal`, `scalar`, `DIGITS`, `EXP`, `INT`, `FLOAT`, `DURATION`, `BYTES` | 001–002. Contrast longest valid tokens, residual identifiers and an invalid single expression. |
| `TEXT`, `STRING`, `INTERPOLATED_STRING`, `ID`, `WS`, `COMMENT` | 003–004, 007. Escaped dollars, invalid characters, identifiers, skipped comments, line boundaries and source ranges. |

## Recovery and decision scenarios

The first number column refers to **one-based data rows** in the [67 decision examples](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/design-decisions.md#L4245-L4311).
The second uses **source line numbers** in the [55 golden recovery scenarios](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/Plan/Governance/03-golden-resume-tests.md#L23-L77).
Ranges include both endpoints. These tables overlap. Keep the two source identifiers when
one fixture serves both. This is a proposed test assignment at the audit date.
Rows 28–29 and 32–34 are new. The 62 earlier cases were matched by exact text. Decision 55 and golden line 37 move to 053 because single-correction handlers can already fail in parallel.
The listed IDs identify the increment to supply each case, with full replay in 060.

| Increment | Decision rows | Golden lines | Assertion |
| --- | --- | --- | --- |
| 011 | — | 23–24 | Restore chained calls and aliases. Publish both queued commands only at the first real suspension. |
| 010 | — | 66–67 | Reject a changed semantic version, binding or unsupported format before dispatch. Repeat with missing nested metadata in 026 and actual bindings at 037. |
| 014 | 28 | — | Combine 005 and 013 controls with safe operations. Add mixed comparison checks in 022 and checked narrowing in 023. |
| 016 | 34 | — | Suspend in the second supplied field, then a default. Compare order and names on restart. |
| 018 | 31–32 | — | Recompile after adding a variant. Require the precise missing arm and preserve group coverage. Reject a field pattern. Narrow or bind the whole value. Repeat with an awaited typed action in 037. |
| 022 | 29 | — | Restore the offset and both floating values from 023. Check the two explicit comparisons yield different results. |
| 024 | 35 | — | Strict nested conversion gives the failing path without the raw input. Optional conversion yields absence. |
| 027 | 38, 45 | — | Keep default an ordinary binding. Distinguish a failed attempt from a successful absence in a fallback chain. |
| 028 | 37, 39, 46 | 31 | Preserve optional success and failure identity. Resume inside the chosen handler without recreating either request. Repeat row 46 with an uncertain primary in 038. |
| 029 | 49 | — | Test optional navigation and the former await-bang spelling through syntax and typing independently. |
| 031 | — | 55 | Retain an earlier pending observation while a fresh read can see resolution. |
| 032 | 48 | — | Preserve prefix order and reject the removed cast spelling before regrouping. |
| 033 | 66 | 69 | Retain eligible notification intents at successful closure. Repeat with uncertain delivery at 038 and an unused registration at 052. |
| 034 | — | 56 | Commit the first failure and its cause. Leave the other join operand inspectable. |
| 035 | 3, 9, 30 | 45–46, 57 | Keep nested direct handles and distinctive source contracts. Forward the same aggregate through both observation forms. |
| 038 | — | 70, 72–74, 77 | Compare guaranteed deduplication, delayed effects, provider invalidation and two unresolved IDs with a ready continuation. |
| 040 | — | 40 | Preserve primitive and composite identity through annotated aliases, including two distinct timer races. |
| 041 | 1 | 58–60, 75 | Accept before acknowledgement. Match one message. Crash around caller withdrawal and defer all matches for a blocked ready caller. |
| 042 | 33, 47, 67 | 63, 65 | Distinguish local panic, child wrapper, termination and nested successful data. Reject incompatible child state. Repeat the warning and silence pairs from 005, 015, 016 and 037 on a spawned function. |
| 043 | 63 | 62, 64 | Serialize child creation, effective cancellation and deadline, including an independently visible late outcome. |
| 045 | 17, 20, 40, 42 | 25–26, 30 | Restore active invocation and enclosing writes. Test repeated positions, nested returns and helper boundaries. |
| 046 | 21–22 | 28 | Compare stopping predicates with filter. Check skipped effects and returns across nested traversals. |
| 047 | 23 | 27, 29, 71 | Restore accumulators and cached keys. A key can queue an effect before a crash without publishing it. |
| 048 | 11–12, 15–16, 18–19, 41 | 49, 52, 54, 76 | Restore one cap, queued losers, aliases and abandoned work. Count creation separately from admission. Exercise a child per row. |
| 049 | 13 | 50 | Restore all reservations for an overlapping member together. Reverse configuration order. |
| 050 | 5, 7–8, 10, 14, 36 | 42–44, 51, 53, 61 | Check zero, impossibility, retained positions, widened sources, overlapping groups, five successes under three slots and withdrawal before refill. |
| 051 | 2, 4, 6, 24, 27 | 41, 47–48 | Activate on a wait or actual submission. Revisit false results after a captured change. Restore pending acceptances before reverse collection. |
| 052 | 25–26, 44, 50, 61, 65 | 32, 68 | Split row 25 between the predicate control at 051 and the handler at 052. Check local accumulators, capture lifetime, forbidden control transfer and duplicate registration. Reconcile one corrective send by ID. |
| 053 | 43, 51, 55, 58, 60, 64 | 35, 37 | Test compensation in an early traversal exit, late successes, independent failures in reverse order and explicit sequencing. |
| 054 | 56–57, 62 | 33, 36 | Preserve shared winners, check the losing join and reject invalid receivers before effects. |
| 055 | 52–54, 59 | 34, 38–39 | Compare lists with a fail-fast correction, preserve every selected error and keep per-handler limits separate. |

Record input fixture, affected hosts, boundary, expected command IDs and count, delivery order,
attempts, external effects, observations, saved state and terminal result. Compare an uninterrupted
trace to crashes on both sides of the affected commit. Normalize independently assigned IDs only
between independent executions. Preserve exact identities across restoration of the same execution.
A missing case or skipped host requires an explicit disposition. The scenarios above have not been
run against a future v0.1 implementation.
