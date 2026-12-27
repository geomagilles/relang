# Findings and dispositions

**2026-12-27** · Reviewed [726de8e](https://github.com/geomagilles/relang/tree/726de8e9543c82443cf64220f3b7bc29e26ad90c)
against [16e6f85](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/README.md). References below identify the source
or test that exposes the issue. IDs refer to the [revised plans](../../ROADMAP.md).
Duplicate reports have one disposition. The checks in the last column are now required
by the plans. Passing them remains future implementation work.

P0 denotes an unsafe or impossible transition, P1 a missing delivery condition, P2
avoidable rework or ambiguity and P3 a clarification. The severities refer to the
original plan. The first three groups include the issues found during the fresh review.

## Critical transitions

| ID | Evidence and impact | Correction and verification |
| --- | --- | --- |
| P0-01 | ReLangCompiler.java:78–85 strips only .re. In the source directory the implicit output for `orders.relang` would have the input name. The existing compiled test always passes -o. Actual overwrite depends on Native Image. | 008–009 require distinct outputs before invoking the compiler, including aliases to imported files. Compare source bytes in disposable fixtures. No destructive experiment was run. |
| P0-02 | DurableRoot.Unwrap returns a source-less ValueFailed. 026 would reject what 027–028 could still produce. BytecodeLowering uses the implementation class of a union to decide whether to preserve absence. | 015 records the intended operation explicitly. 026 moves genuine optional absence to panic and replaces synthetic failure fixtures. 028 propagates existing failures. 029 retires propagating bang. Verify successful absence and old-state refusal independently. |
| P0-03 | ReLangFailure.aggregate omits causes. AwaitableTable and DurableWorker use a sibling cancellation reason outside Failure §4.1. Enforcing the final codec in one step would break live joins and races. | 026 preserves real cause trees and documents a temporary versioned exception for existing automatic cancellation. 034–035 remove the producers and then reject the legacy reason. Round-trip live failures at every transition. Never invent source IDs or relabel reasons. |

## Language, migration and tooling

| ID | Evidence and impact | Correction and verification |
| --- | --- | --- |
| P1-01 | `let m = 7; 1m` returns 7 in 000. ReLangDuration.toString also renders 60,000 ms as `1min`. The original 001 promised an additive change and incorrect printed output. | 001 distinguishes stored values from exact CLI text. Test an explicitly separated pair of statements, a bound suffix with bad separators, longest suffixes, zero and overflow. 002–003 include separator and dollar migrations. |
| P1-02 | ReLangTypeChecker accepts mismatched block results and treats missing types too permissively. BytecodeLowering returns the trailing declaration value. A required argument after a default currently fails RL2020. | 005 checks actual required slots, implicit exits and unknown types. 007 migrates final declarations, assignments and no-else statements to unit. Check old and new results, named defaults and restored arguments. |
| P1-03 | ReLang.g4:56–57 supports ranges only. The product loop in 015 and Failure §6.3 require list iteration. | 007 supplies single-evaluation list traversal with empty and suspended cases. 015–016 add product and record bindings. 060 exercises real causes in order. |
| P1-04 | ReLangType accepts none for every target. A typed optional guard fails RL2006. ReLangProduct flattens right-nested operands. These rules break selection examples and saved shapes. | 015 rejects unadmitted absence, preserves nesting and distinguishes optional handles from optional payloads. 019 adds narrowing. 045 tests invalidation after a captured write. 050 guards an optional selection before indexing. |
| P1-05 | Legacy match patterns can run an effect and suspend. DurableContinuationTest and BytecodeBackendTest also use the old tighter await. Switching precedence without migration can change which operand gets awaited. | 018 preserves a single evaluated subject and ordered conditions. 027 migrates old await-bang forms before regrouping. Exercise fallback-typed arithmetic and Boolean execution separately from parse controls. Rename keyword collisions at their introduction. |
| P1-06 | BytecodeCompiler indexes by bare names and local sites. ModuleFile holds one source. Two private helpers in different modules could resume at the wrong site. | 008–010 bundle relocatable modules with entry identity. Exercise colliding names, deterministic qualified sites, multi-file diagnostics and invalidated dependencies before resume. |
| P1-07 | conformance/check.py matches code and position separately. The wrong diagnostic at column 1 can mask an expected code at column 12. The checker and harness also lack nonfatal warning assertions. | 001 pairs code and location. 004–006 require precise spans, severity, a successful result with a warning and silence on a control. 009 tests separate UTF-16 locations across files. |
| P1-08 | LspQuickFixSuggester guesses declarations and may remove an effectful argument. LspCodeActionMapper can offer stale edits. A VSIX test assumes a guessed declaration is preferred. | 004 revalidates text and version, separates advice from safe edits and replaces the unsafe preferred-edit assertion. 030 checks negotiated hover and refreshed hints. 045–048 and 052–055 include warning and silence pairs. |
| P1-09 | VS Code host.cjs loads unpacked contents as a development extension. ReLangEditorTest checks bundle bytes and local IDE behavior. NativeInterpreterTest can finish a suspension inside a JVM worker. | 001 tests installed editor artifacts and live token scopes. 008 associates both extensions. 011–012 require a fresh native or compiled process to consume the event itself and separate mixed-process evidence. |
| P1-10 | DocumentationTest and the conformance adapter assume scripts. The production grammar and SpecificationGrammarTest can be from a different revision than the plan. | 008–012 assign discovery, module entry and event drivers. 059 compares a pinned grammar suite with actual parsing and execution. 060 checks coverage manifests and real documentation reports. |

## Delivery and recovery

| ID | Evidence and impact | Correction and verification |
| --- | --- | --- |
| P1-11 | ReferenceRunner.next executes outstanding handlers before version selection and can execute B again on a second invocation. Simulated echo cannot demonstrate safe charging. | 010 checks format, semantics and bindings before any handler. Use archived writer bytes. 037 records attempts and caches undelivered results. Test A then B across a crash and gate non-repeatable dispatch on 038. |
| P1-12 | CheckedSource, BytecodeLowering and DurableWorker expose intermediate commits. AwaitableTable can consume during registration or settle multiple timers in one tick. | 011 makes event, resumed step and intents indivisible. Contrast independent overdue timer events with multiple decisions caused by one event. 033 distinguishes an unsent withdrawal from a sent B with a queued success. |
| P1-13 | CheckReference expects delivery to stop on completion. Changing this could send an abandoned notification before source cancellation exists. | 011–012 retain the outbox and require review of existing owners before enabling post-close delivery. Keep dependent programs on their archived build until 033 if needed. Repeat under failure, panic, cancellation, uncertain sends, spawn, caps and an unused handler. |
| P1-14 | StepProgram compares the arriving ID to the awaited ID. A leaf can wake a different composite. SnapshotHandles can omit operands during pruning. | 034–035 retain graph reachability and recompute the saved wait after propagation. Restart a nested race after one leaf settles. 051 distinguishes a decided selection from a completed collection. |
| P1-15 | In 000 a shared pending operand can escape sibling cancellation. Explicit graph cancellation reaches that operand. A caller waiting elsewhere can also miss the chance to withdraw a receive. | 033–035 exercise both ownership cases. Review private withdrawals and caller timing. Require an explicit change of workflow where no equivalent automatic migration exists. |
| P1-16 | StepValidator rejects managed timers and receives. 038 needed timer events before 040. 041 could run without the outcome-unknown rule. | Move 040 before 038. Separate local registration and withdrawal in 011 and 033 from external ingress in 041. Require 038 before 041 and uncertain-send replay inside 045. |
| P1-17 | A lost post-commit acknowledgement differs from a missing provider result. An unrelated uncertain send can block a ready caller, allowing premature signal consumption or refill. | 038 starts two authorized operations before losing responses. Preserve a committed winner and test exhausted or fenced attempts. 041 and 048–049 defer all matching and refill for a blocked ready caller. Repeat across restart. |
| P1-18 | ReLangFailure checks a family name, which cannot validate the declared fields. Optional failure telemetry can also obscure whether a branch is pending. | 026 and 037 test malformed same-name members and fields at checking, encoding and ingress. Link reports by failure ID. Remove optional reports without losing required evidence or changing matching. |
| P1-19 | A late child report cannot reverse FunctionTimedOut. Treating every returned cancellation failure as actual child cancellation also changes wrapper identity. | 042–043 test returned, propagated and nested failures, pre-creation fences and independent child reports. Apply the conservative boundary for 058 below. |
| P1-20 | 052 originally covered only successful corrections. Even one registered booking can be pending, late, fail correction or return a fail-fast join. | 052 checks immediate withdrawal, late success, fresh call IDs with cached correction failures and the first join warning. 053 distinguishes request from effective cancellation. 055 tests multi-correction caps and ordered errors. |
| P1-21 | The original register mapped historical governance IDs without assigning the expanded crash traces. An example in 059 also required loser-only and list correction support without both prerequisites. | Map the 117 source rows in [coverage](coverage.md#recovery-and-decision-scenarios) and require per-host fixtures. Require 054 and 055 before 059. The unresolved cases still gate 060. |

## Smaller corrections and rejected assumptions

- **P2-01**. Moved object-vs-block and effectful optional member controls to 021.
  Parentheses disambiguate an empty object. A keyed object already parses unambiguously.
- **P2-02**. Require 023 before the negative source-cast test in 031. Remove the unrelated
  decoder prerequisite from 039 and exercise it at migration. Keep the deadline interaction
  in 053. Defer tests requiring a list of corrections from 053 to 055.
- **P2-03**. 059–060 retain a benchmark, debugger and mixed-process disposition.
  Warming a JVM does not establish native throughput or production readiness.
- **P2-04**. A dated placeholder followed by another paragraph could pass the audit helper.
  Check the latest dated section and test a later genuine result as a control.
- **P3-01**. The baseline already rejects untyped parameters with RL2005. Keep that test.
  The actual change in 005 is checking required slots and implicit block returns.
- **P3-02**. A payment decline is an adapter decision. The selected GET fixture maps a
  final 404 to a family error. Exclude other clients and provider operations from this claim.
- **Rejected blanket requirements**. A future host producer can be exercised initially
  with typed codec fixtures when no public producer exists. This cannot replace a live test
  of an existing producer. Historical sprint order and guide-only integrations do not change
  the normative target. The review found no basis for renumbering delivered or planned IDs.

## Decisions reserved for maintainers

The [design checklist](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/design-decisions.md#integration-checklist)
leaves three genuine boundaries open. Each restriction below is a proposed temporary
implementation limit. It must be enforced before effects and documented at the first
affected increment. If safe containment cannot be demonstrated, that increment stays open.

| Decision | First affected step and temporary restriction | Evidence needed to remove it |
| --- | --- | --- |
| 056 | 053 admits only provably nonoverlapping registrations. | Specify the exact handlers and ordering for a composite registered alongside a member. |
| 057 | 054 excludes loser-only compensation where a winning path could contain a selection. | Define protection for pending acceptances, the empty decision and impossible quorum. |
| 058 | 043 limits child deadlines to proven paths without external effects. Ordinary spawns remain available. | Identify the party responsible for reconciling late child effects and its retained evidence. |
