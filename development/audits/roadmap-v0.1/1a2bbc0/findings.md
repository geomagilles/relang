# Findings and decisions at 1a2bbc0

**2026-12-27.** The [previous review](../findings.md) describes the earlier plan at
its own specification pin. This review covers the [new target](https://github.com/geomagilles/relang/tree/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1)
and the [plans](../../../ROADMAP.md) revised from `c032ac4`. Requirements below refer to
the [canonical text](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md)
and [failure model](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-failures-proposal.md).
Each correction changes what an increment must demonstrate. The [checks run](verification.md)
separate today's observations from the proposed acceptance tests.

## Changes to the target

| Decision | Counterexample to the old plan | Revised ownership and proof |
| --- | --- | --- |
| 10.2 | A comparison of 9007199254740993 with 9007199254740992.0 loses a bit if the Int is implicitly rounded. | 002 supplies explicit conversion before 005 tightens calls and assignments. 013–014 require like arithmetic operands. 023 supplies checked narrowing before 022 compares both explicit choices across restart. |
| 11.2 | A field pattern in a match arm was pending. It is now deferred. | 018 rejects it even in a product. Bind the complete record, then extract in the arm body. Repeat after awaiting a typed action in 037. |
| 12.1 | A brace initializer in the baseline is now either a syntax error or a lambda on the wrong target. | 016 uses the 005 call rules and 009 lookup. Migrate by label in textual order. Check defaults, repeated types, aliases, variants, signals and spawned calls through 042. |

## Independent review

P1 identifies a missing delivery condition, P2 a sequencing or migration weakness
and P3 a stale reference. Each entry below gives the first affected steps, the failure
that could evade the initial plan, and the check added to catch it.

| ID | Evidence and impact | Correction and verification |
| --- | --- | --- |
| P1-01 | The pinned lexer splits `1__0m` into 1 and `__0m`. A block can accept both statements. A blanket rejection would change a bound-name program. | 001, 002, 059 compare the tokens and both valid orders. Group the expression on the script path so no trailing command is possible. Reject the extra identifier in the pinned module expression. Preserve ordinary statement splitting. See the [grammar probes](verification.md#reference-grammar-in-isolation). |
| P1-02 | Literals suppresses lexer errors. The current hosts return 1 for `"${1@}"` even with the parser at EOF. | 003–004 reject invalid characters at the original offset, including after an emoji. Ensure zero commands. |
| P1-03 | A forward reference can retain an unknown type in ReLangTypeChecker. Swapping two declarations changes an incorrect Int result from accepted Bool to RL2001. | 005 checks inferred results before use. Compare both orders, a numeric mismatch, a converted success and an imported call in 009. |
| P1-04 | SignalPayload and DurableWorkerTest admit 1L under Float. The checker alone cannot secure that ingress. | 005 validates host tags before mutation under both codecs. Recheck linked types in 009, recursive inputs in 025 and signal acknowledgement in 041. |
| P1-05 | StepProgram.external sees no handle in an empty list. A declared list of handles still fails §4.6. | 008 and 012 refuse unproven signatures before starting work. 025 exercises empty inputs, inactive sealed members and payload checks across the ABI. |
| P1-06 | ReferenceRunner can execute B while selecting A. WorkflowRunner can retain A until publication acknowledgement. | 011–012 check restart after resolving A while its publication acknowledgement is missing. Require no redispatch of A and only eligible surviving work. Recheck uncertain delivery in 038. |
| P1-07 | The worker’s bulk timer test can choose A when B has an earlier queued event with the same timestamp. | 011 separates firings and request deadlines. Reverse the queue, recover between events and test a shared-leaf tie. Repeat externally in 040. |
| P1-08 | Bare products in ProductUnionTypeTest and StepProgramTest violate the new grammar. A flat three-way join can also disagree with the nested type even after changing ReLangProduct. | 015 migrates product parentheses and the AwaitableTable and AwaitableHandle producers. 026 and 034–035 check parenthesized and named operands separately from collected value shape. |
| P1-09 | LspQuickFixSuggester can search past a constructor and put a guessed field in the following block. | 016 retires the brace search. On a missing field before an if block verify no misplaced action. Check reviewed labels on a valid call through LSP and installed VSIX. |
| P1-10 | The editor’s bare checker and StepProgram can see different binding signatures. A label suggestion can outlive a provider change. | 037 reloads a binding without changing the source. Compare one warning then a type error, withdrawn suggestion and no dispatch across hosts. |
| P1-11 | A missing source ID is only one possible violation of Failure §2.4. A sibling ID can be present and wrong. | 026 rejects inconsistent origin and ID data. Contrast the shared acyclic graph in 035 and the corrective source in 053. Never infer a source from optional telemetry. |
| P1-12 | Rejecting all structures containing handles can also reject comparison of a union source with one compatible handle (§4.7). | 031 tests the active alias, another handle, absence, a product and a list after restoration. Keep structural container comparisons illegal. |
| P1-13 | A predicate that stops at the first acceptance can hide a panic on a later candidate (§6.8). | 030 checks transitive effects beyond an optimization limit. 051 activates a two-input selection, contrasts count zero, and repeats after a saved acceptance. |
| P1-14 | Single-correction handlers can already fail in parallel at 053. Waiting until 055 misses a valid route to 054. | Move decision 55 and golden line 37 to 053. Fail B before A, restart, settle C late and require errors A then B. Replay with multiple corrections per handler in 055. |
| P1-15 | The ordinary conformance adapter skips events/queued. Its success cannot certify positional observation. | 036 checks both the queued control and its list successor via the 011 scenario adapter in GoldenRecoveryTest and runnerTest. |
| P1-16 | The old checker admits `none` in a required Int slot. Waiting until 015 to reject it would make the cast at 002 unsafe. | 002 migrates all three RL3001 required-slot fixtures and refuses unproven operands. 005 expands validated results. 015 repeats the controls through normalized types. |
| P1-17 | A suspended default evaluated in a new child would see the wrong execution and create the child too early. | 042 captures the parent ID before a later default waits. Restore once before creating the child. In 052 distinguish omitted defaults from child-body effects. |
| P1-18 | events/queued uses a step-only dispatch helper. Raw arithmetic on its result cannot serve as a typed managed fixture through the fallible migration. | 005 binds typed echoes and projects all three successes. 011 compares paths. 027 preserves grouping and 028 migrates the projections. 036 compares both traces without depending on application bindings. |
| P1-19 | An eager join can construct its result before a selected member has returned. A standalone selection or race does not exercise this path. | 051 commits a decided join with absent data. Resume after one member fails. Retain the failure in the list and the other operand’s value. |
| P2-01 | The current grammar allows a trailing list comma and groups equality with ordering. | 020 migrates `[1,]`. 022 checks `true == 1 < 2` and an explicitly invalid regrouping. |
| P2-02 | StepProgramTest uses an unknown annotation and a final declaration in tests meant to detect a transferred handle. | 005 and 007 preserve the intended rejection with a known type and explicit final read. Contrast the new Unit result. |
| P2-03 | 035 lacks producers for two cancellation codes. Requiring all four live at this point would rely on later features. | Use live requested and owner cases, typed fixtures for parent and compensation, then real producers at 042 and 052–053. |
| P2-04 | Removing automatic join cancellation in 034 leaves a legacy race producer. Both can still share b. | Test a winning race while waiting for a shared join in 034 and 035. Verify b stays available after the race migration. |
| P3-01 | Old decision 41 now describes child positions. That workflow needs later increments. | 038 links to the bound-handler crash at row 46. Recheck all prior mappings by source text in [coverage](coverage.md). |

## Limits and rejected alternatives

- Keep 038 before 041 so the external signal service can buffer an input behind
  an uncertain charge on first use. The [dependency review](dependencies.md) records
  the alternatives. Drop the redundant 008 dependency on 002.
- Directly requiring 023 in 005 or 013 would create a cycle. The total conversion can
  ship before the panic path. Do not insert numeric conversions automatically.
- The grammar accepts a syntactically valid comparison between an Int and a Float.
  Rejection belongs to type checking. Keep the two grammar and execution suites separate.
- Keep the [three open decisions](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/design-decisions.md#integration-checklist)
  under 056–058. The [prior restrictions](../findings.md#decisions-reserved-for-maintainers)
  on overlapping registrations, winning selections and late child effects still apply.
  If safe containment cannot be proven in 043, 053 or 054, keep the affected increment open.
