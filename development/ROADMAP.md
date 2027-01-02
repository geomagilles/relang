# Implementation roadmap

**Next** [049 — Combine limits across shared graphs](versions/049-overlapping-limits/README.md). [088](versions/088-worker-recovery/verification.md) passed standard verification. The [076–088 native checks](versions/088-worker-recovery/verification.md#combined-native-results) passed. 045–048 remain pending through 049.
[067](versions/067-positional-names/verification.md) and [068](versions/068-compound-assignment/verification.md) passed.
Verified through [036](versions/036-positional-await/verification.md), including [022](versions/022-equality/verification.md). [061](versions/061-execution-protocol/verification.md), [062](versions/062-transition-engine/verification.md), [063](versions/063-runner-module/verification.md), [066](versions/066-remove-checkpoint-and-helpers/verification.md), [064](versions/064-native-runner/verification.md) and [065](versions/065-python-sdk/verification.md) also passed.
Use the [current language](LANGUAGE.md) for what runs today and the
[target register](COMPLIANCE.md#target-coverage) for the gaps behind this sequence.

## Planning basis

Target [ReLang v0.1](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/README.md) at `2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8` (2026-12-28).
The [layout comparison](audits/spec-layout.md) preserves the language target from `1a2bbc0`.
The target includes PR #33 and three decisions since the [first audit](audits/roadmap-v0.1/README.md).
Use explicit numeric conversions (10.2), keep record patterns outside v0.1 (11.2) and
use ordinary calls for construction (12.1). The numeric rule supersedes the older promotion
examples in [S2](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/Plan/S2-types-primitives-optionnels.md) and [ticket RL-S2-102](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/Plan/Tickets/tickets.csv). The [new audit](audits/roadmap-v0.1/1a2bbc0/README.md) records the changes.
For 012–015, 019–024, 026, 029, 037, 040–043, 048, 050 and 059–066, use [the revised numeric, navigation, absence and recovery rules](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#41-values-and-literals) at `3195b864788809ef6384afd13fcf26a0c424f2ac` from [PR #45](https://github.com/geomagilles/relang/pull/45). For record bindings, union aliases and handle inspection use [the revised language specification](https://github.com/geomagilles/relang/blob/2c307b3b76f79ced8fe517919d0e904a5884f753/specs/v0.1/relang-spec-v0.1-canonique.md) at `2c307b3b76f79ced8fe517919d0e904a5884f753`. Other pins and delivered evidence remain unchanged.

No uncommitted design input is assumed. The [000 scope](versions/000-baseline/README.md) keeps its original pin.

The [canonical text](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md), [grammar](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/ReLangV01.g4)
and [failure model](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-failures-proposal.md) govern the target.
[Decisions](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/design-decisions.md#integration-status) explain them.
The source links below use the planning revision unless an increment records a newer pin.
020 and 021 retain [optional navigation](https://github.com/geomagilles/relang/pull/47) and the [optional map lookup cases](versions/021-map-json/README.md#optional-map-lookup).
For example, inspect the target without switching the working tree with
`git show 2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8:specs/v0.1/ReLangV01.g4`.
Use `$spec-diff` before implementing against a newer design. Never copy a pin over local drafts.

### Decisions from issue 91

For 067 and 068 use [the revised v0.1 specification](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md) at `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`.
Apply its diagnostic and assignment rules and matching grammar to later increments alongside their existing scoped pins.
The [UX discussion #91](https://github.com/geomagilles/relang/issues/91) also adds runner tooling in 072–074. Their specification links identify existing execution constraints. The commands themselves are tooling proposals. The CLI change in 075 uses the same `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14` pin and [RFC 008](decisions/008-unified-execution.md).

- Keep JSON conversion explicit with `as` and `as?` (024). Preserve the distinction between `catch return` and optional unwrap in 026–029. Do not introduce shorthand labels.
- Keep sequential `map`, `filter`, `find`, `any`, `all`, `reduce(initial)` and stable sorting in 045–047. Use safe indexing for the first and last elements. Evaluate `sumOf` and `groupBy` separately before extending the target.
- Defer record patterns in `match`, `if let`, compound durations and conversions, and optional braces for a single statement. Points 3, 4, 8 and 11 have no scheduled work. Leave 069–071 unallocated.
- Study the [open compensation decisions](#decisions-needed-for-full-compensation) in parallel. This leaves 056–058 blocked until their own decisions are recorded.

## Reading the sequence

Read top to bottom for the recommended order. The **Requires** column lists direct prerequisites. Their own prerequisites also apply.
The [independent review](audits/roadmap-v0.1/1a2bbc0/README.md) records the cases used to challenge this sequence.
IDs remain stable when prerequisites move. In particular, 023 supplies checked Float-to-Int conversion
before the precision tests in 022. The timer event in 040 precedes reconciliation in 038.
Each title opens the acceptance cases, migration risks and full specification references.
The **Source** column links the primary requirement. Check the [delivery rule](#every-increment)
even when the proposed change is small. A future plan records intended checks, never a passing result.

| ID | Increment | Requires | Status | Plan | Evidence |
| --- | --- | --- | --- | --- | --- |
| 000 | [Functional baseline](versions/000-baseline/README.md) | None | Done | [Checklist](versions/000-baseline/plan.md) | [Full verification](versions/000-baseline/verification.md) |

### Literals and diagnostics

Start with `1m` on the existing launcher. Each row includes CLI, editor and documentation checks from day one. Qualify native cases on demand and before release.

| ID | Increment | Source | Requires | Status | Plan | Evidence |
| --- | --- | --- | --- | --- | --- | --- |
| 001 | [Minute literals and digit separators](versions/001-duration-minutes/README.md) | [§4.1](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#41-values-and-literals) | 000 | Done | [Plan](versions/001-duration-minutes/plan.md) | [Record](versions/001-duration-minutes/verification.md) |
| 002 | [Scalar tokens and explicit conversion to Float](versions/002-literal-boundaries/README.md) | [§4.1](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#41-values-and-literals) | 000 | Done | [Plan](versions/002-literal-boundaries/plan.md) | [Record](versions/002-literal-boundaries/verification.md) |
| 003 | [Checked string interpolation](versions/003-interpolation/README.md) | [§10.2](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#102-strings-and-expressions) | 000 | Done | [Plan](versions/003-interpolation/plan.md) | [Record](versions/003-interpolation/verification.md) |
| 004 | [Located diagnostics across hosts](versions/004-diagnostic-locations/README.md) | [§10.3](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#103-compiler-and-editor-diagnostics) | 000 | Done | [Plan](versions/004-diagnostic-locations/plan.md) | [Record](versions/004-diagnostic-locations/verification.md) |

### Functions, modules and recovery

Run a named entry, resolve its imports and recover the same execution after a crash. Keep a working launch path throughout the migration.

| ID | Increment | Source | Requires | Status | Plan | Evidence |
| --- | --- | --- | --- | --- | --- | --- |
| 005 | [Typed functions and ordered defaults](versions/005-function-contracts/README.md) | [§5.1](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#51-named-functions) | 002, 004 | Done | [Plan](versions/005-function-contracts/plan.md) | [Record](versions/005-function-contracts/verification.md) |
| 006 | [Immutable let and mutable var](versions/006-visible-mutation/README.md) | [§5.1](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#51-named-functions) | 005 | Done | [Plan](versions/006-visible-mutation/plan.md) | [Record](versions/006-visible-mutation/verification.md) |
| 007 | [Lines, blocks and loop control](versions/007-statement-boundaries/README.md) | [§10.1](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#101-statement-and-brace-boundaries) | 006 | Done | [Plan](versions/007-statement-boundaries/plan.md) | [Record](versions/007-statement-boundaries/verification.md) |
| 008 | [Run a named module function](versions/008-module-entry/README.md) | [§5.3](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#53-modules) | 001, 003, 007 | Done | [Plan](versions/008-module-entry/plan.md) | [Record](versions/008-module-entry/verification.md) |
| 009 | [Imports, visibility and re-exports](versions/009-module-graph/README.md) | [§5.3](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#53-modules) | 008 | Done | [Plan](versions/009-module-graph/plan.md) | [Record](versions/009-module-graph/verification.md) |
| 010 | [Resume the matching build](versions/010-build-identity/README.md) | [§3.4](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#34-code-and-snapshot-compatibility) | 009 | Done | [Plan](versions/010-build-identity/plan.md) | [Record](versions/010-build-identity/verification.md) |
| 011 | [Commit one event and its whole command batch](versions/011-event-commit/README.md) | [§9.1](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) | 010 | Done | [Plan](versions/011-event-commit/plan.md) | [Record](versions/011-event-commit/verification.md) |
| 012 | [Execution identity and host lifecycle](versions/012-execution-lifecycle/README.md) | [§3.5](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#35-execution-lifecycle-and-host-operations) | 011 | Done | [Plan](versions/012-execution-lifecycle/plan.md) | [Record](versions/012-execution-lifecycle/verification.md) |

### Unified execution

[Accepted RFC 008](decisions/008-unified-execution.md) puts the transition rules in relang-core
and host services in relang-runner before 013 introduces new failure and resource semantics.
Immediately after 063, 066 removes the manual `checkpoint` statement and both handle helpers.
Starting now, use real operations and deterministic events in new examples and positive tests.
Use `checkpoint`, `resolved(value)` and `pending()` as obsolete syntax only in rejection tests.

| ID | Increment | Source | Requires | Status | Plan | Evidence |
| --- | --- | --- | --- | --- | --- | --- |
| 061 | [Unified execution protocol](versions/061-execution-protocol/README.md) | [§9.1](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) | 012 | Done | [Plan](versions/061-execution-protocol/plan.md) | [Record](versions/061-execution-protocol/verification.md) |
| 062 | [Deterministic transition engine](versions/062-transition-engine/README.md) | [§3.3](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#33-resume) | 061 | Done | [Plan](versions/062-transition-engine/plan.md) | [Record](versions/062-transition-engine/verification.md) |
| 063 | [Separate relang-runner module](versions/063-runner-module/README.md) | [§9.2](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation) | 062 | Done | [Plan](versions/063-runner-module/plan.md) | [Record](versions/063-runner-module/verification.md) |
| 066 | [Remove `checkpoint`, `resolved(value)` and `pending()`](versions/066-remove-checkpoint-and-helpers/README.md) | [§9.1](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§6.1](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#61-effect-boundary) | 063 | Done | [Plan](versions/066-remove-checkpoint-and-helpers/plan.md) | [Record](versions/066-remove-checkpoint-and-helpers/verification.md) |
| 064 | [Core and runner in one librelang](versions/064-native-runner/README.md) | [§9.1](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) | 066 | Done | [Plan](versions/064-native-runner/plan.md) | [Record](versions/064-native-runner/verification.md) |
| 065 | [relang-python SDK](versions/065-python-sdk/README.md) | [§3.5](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#35-execution-lifecycle-and-host-operations) | 064 | Done | [Plan](versions/065-python-sdk/plan.md) | [Record](versions/065-python-sdk/verification.md) |

### Values, data and transfer

Make local errors predictable, then build typed data that can cross process boundaries without leaking handles.

| ID | Increment | Source | Requires | Status | Plan | Evidence |
| --- | --- | --- | --- | --- | --- | --- |
| 013 | [Exact integers and terminal panic](versions/013-integer-panic/README.md) | [§3.6](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#36-panic) | 065 | Done | [Plan](versions/013-integer-panic/plan.md) | [Record](versions/013-integer-panic/verification.md) |
| 014 | [Parse integers and guard individual operators](versions/014-safe-arithmetic/README.md) | [§4.1](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#41-values-and-literals) | 013 | Done | [Plan](versions/014-safe-arithmetic/plan.md) | [Record](versions/014-safe-arithmetic/verification.md) |
| 015 | [Aliases, unions and ordered products](versions/015-type-algebra/README.md) | [§4.4](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#44-products-and-unions) | 007 | Done | [Plan](versions/015-type-algebra/plan.md) | [Record](versions/015-type-algebra/verification.md) |
| 023 | [Strict and optional numeric casts](versions/023-numeric-casts/README.md) | [§4.7](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#47-equality-and-conversions) | 013, 015 | Done | [Plan](versions/023-numeric-casts/plan.md) | [Record](versions/023-numeric-casts/verification.md) |
| 016 | [Constructor calls and field defaults](versions/016-record-construction/README.md) | [§4.5](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#45-named-data) | 009, 015 | Done | [Plan](versions/016-record-construction/plan.md) | [Record](versions/016-record-construction/verification.md) |
| 017 | [Closed variant declarations](versions/017-sealed-variants/README.md) | [§4.5](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#45-named-data) | 016 | Done | [Plan](versions/017-sealed-variants/plan.md) | [Record](versions/017-sealed-variants/verification.md) |
| 018 | [Exhaustive match and type tests](versions/018-exhaustive-match/README.md) | [§4.4](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#44-products-and-unions) | 017 | Done | [Plan](versions/018-exhaustive-match/plan.md) | [Record](versions/018-exhaustive-match/verification.md) |
| 019 | [Lazy defaults and optional navigation](versions/019-optionals/README.md) | [§4.2](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#42-optionals) | 016 | Done | [Plan](versions/019-optionals/plan.md) | [Record](versions/019-optionals/verification.md) |
| 020 | [List construction, indexing and slices](versions/020-list-access/README.md) | [§4.3](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#43-collections) | 013, 019 | Done | [Plan](versions/020-list-access/plan.md) | [Record](versions/020-list-access/verification.md) |
| 021 | [Immutable maps and JSON object literals](versions/021-map-json/README.md) | [§4.3](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#43-collections) | 013, 018, 019, 020 | Done | [Plan](versions/021-map-json/plan.md) | [Record](versions/021-map-json/verification.md) |
| 022 | [Structural equality and same-type numeric comparisons](versions/022-equality/README.md) | [§4.7](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#47-equality-and-conversions) | 020, 021, 023 | Done | [Plan](versions/022-equality/plan.md) | [Record](versions/022-equality/verification.md) |
| 024 | [Decode JSON into typed records](versions/024-record-decoding/README.md) | [§4.7](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#47-equality-and-conversions) | 021, 023 | Done | [Plan](versions/024-record-decoding/plan.md) | [Record](versions/024-record-decoding/verification.md) |
| 025 | [Recursive transfer checks](versions/025-transfer-boundary/README.md) | [§4.6](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#46-durability-and-transfer) | 011, 021 | Done | [Plan](versions/025-transfer-boundary/plan.md) | [Record](versions/025-transfer-boundary/verification.md) |

### Call diagnostics and mutable locals

067 and 068 are independent of failure syntax. The explicit 026–036 delivery request starts 026 before 068 without changing the prerequisites of either increment.

| ID | Increment | Source | Requires | Status | Plan | Evidence |
| --- | --- | --- | --- | --- | --- | --- |
| 067 | [Recognize matching positional names](versions/067-positional-names/README.md) | [§10.3](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#103-compiler-and-editor-diagnostics) | 005, 016, 025 | Done | [Plan](versions/067-positional-names/plan.md) | [Record](versions/067-positional-names/verification.md) |
| 068 | [Update mutable locals with compound assignment](versions/068-compound-assignment/README.md) | [§5.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#51-named-functions) | 006, 013, 025 | Done | [Plan](versions/068-compound-assignment/plan.md) | [Record](versions/068-compound-assignment/verification.md) |

### Failures and coordination

Provide an explicit propagation path before changing `!`. Provide cancellation before removing automatic sibling cancellation.

| ID | Increment | Source | Requires | Status | Plan | Evidence |
| --- | --- | --- | --- | --- | --- | --- |
| 026 | [Runtime-owned failures and root outcomes](versions/026-runtime-failures/README.md) | [§7.1](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#71-unique-type) | 022, 025 | Done | [Plan](versions/026-runtime-failures/plan.md) | [Record](versions/026-runtime-failures/verification.md) |
| 027 | [Fallible signatures and lazy catch](versions/027-fallible-defaults/README.md) | [§6.2](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#62-wait-await-and-propagation) | 026 | Done | [Plan](versions/027-fallible-defaults/plan.md) | [Record](versions/027-fallible-defaults/verification.md) |
| 028 | [Bound handlers and early return](versions/028-catch-return/README.md) | [§6.2](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#62-wait-await-and-propagation) | 027 | Done | [Plan](versions/028-catch-return/plan.md) | [Record](versions/028-catch-return/verification.md) |
| 029 | [Make postfix bang unwrap an optional](versions/029-optional-unwrap/README.md) | [§6.2](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#62-wait-await-and-propagation) | 028 | Done | [Plan](versions/029-optional-unwrap/plan.md) | [Record](versions/029-optional-unwrap/verification.md) |
| 030 | [Show transitive suspension and purity](versions/030-effect-inference/README.md) | [§5.1](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#51-named-functions) | 028 | Done | [Plan](versions/030-effect-inference/plan.md) | [Record](versions/030-effect-inference/verification.md) |
| 031 | [Handle contracts, identity and observations](versions/031-handle-sources/README.md) | [§6.1](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#61-effect-boundary) | 030 | Done | [Plan](versions/031-handle-sources/plan.md) | [Record](versions/031-handle-sources/verification.md) |
| 032 | [Separate direct selection from collection](versions/032-wait-await/README.md) | [§6.2](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#62-wait-await-and-propagation) | 029, 031 | Done | [Plan](versions/032-wait-await/plan.md) | [Record](versions/032-wait-await/verification.md) |
| 033 | [Explicit cancellation and owner closure](versions/033-explicit-cancel/README.md) | [§6.7](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#67-ownership-cancellation-and-observation) | 031 | Done | [Plan](versions/033-explicit-cancel/plan.md) | [Record](versions/033-explicit-cancel/verification.md) |
| 034 | [Join without canceling siblings](versions/034-direct-joins/README.md) | [§6.4](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#64-composition) | 032, 033 | Done | [Plan](versions/034-direct-joins/plan.md) | [Record](versions/034-direct-joins/verification.md) |
| 035 | [Stable winners without implicit cancellation](versions/035-direct-races/README.md) | [§6.4](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#64-composition) | 034 | Done | [Plan](versions/035-direct-races/plan.md) | [Record](versions/035-direct-races/verification.md) |
| 036 | [Collect a list by input position](versions/036-positional-await/README.md) | [§6.2](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#62-wait-await-and-propagation) | 032, 033 | Done | [Plan](versions/036-positional-await/plan.md) | [Record](versions/036-positional-await/verification.md) |

### Execution diagnostics and CLI events

Use 075 to deliver one explicit event at a time and 072 and 073 to observe the action scenarios from 037 onward. Keep live observation separate from replay.

| ID | Increment | Source | Requires | Status | Plan | Evidence |
| --- | --- | --- | --- | --- | --- | --- |
| 072 | [Trace execution events and commands](versions/072-execution-trace/README.md) | [§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) | 035, 036, 063 | Done | [Plan](versions/072-execution-trace/plan.md) | [Record](versions/072-execution-trace/verification.md) |
| 073 | [Inspect saved executions without effects](versions/073-state-inspection/README.md) | [§3.5](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#35-execution-lifecycle-and-host-operations) | 072 | Done | [Plan](versions/073-state-inspection/plan.md) | [Record](versions/073-state-inspection/verification.md) |
| 075 | [Require explicit CLI events](versions/075-explicit-cli-events/README.md) | [§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) | 073 | Done | [Plan](versions/075-explicit-cli-events/plan.md) | [Record](versions/075-explicit-cli-events/verification.md) |

### Actions, signals and child executions

Use local providers and a controlled clock. Demonstrate a recoverable charge, a 24-hour approval and an independent child.

| ID | Increment | Source | Requires | Status | Plan | Evidence |
| --- | --- | --- | --- | --- | --- | --- |
| 037 | [Typed actions and captured delivery policy](versions/037-action-bindings/README.md) | [§9.3](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#93-policy-visibility) | 033, 067, 075 | Done | [Plan](versions/037-action-bindings/plan.md) | [Record](versions/037-action-bindings/verification.md) |
| 040 | [UTC reads and absolute timers](versions/040-durable-clock/README.md) | [§6.5](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#65-timers-and-deadlines) | 035 | Done | [Plan](versions/040-durable-clock/plan.md) | [Record](versions/040-durable-clock/verification.md) |
| 038 | [Reconcile uncertain external outcomes](versions/038-reconciliation/README.md) | [§9.2](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation) | 037, 040 | Done | [Plan](versions/038-reconciliation/plan.md) | [Record](versions/038-reconciliation/verification.md) |
| 039 | [HTTP request and business response](versions/039-http-action/README.md) | [§11](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#11-short-canonical-example) | 038 | Done | [Plan](versions/039-http-action/plan.md) | [Record](versions/039-http-action/verification.md) |
| 041 | [Durable signals and approval deadlines](versions/041-approval-signals/README.md) | [§6.6](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#66-signals) | 038 | Done | [Plan](versions/041-approval-signals/plan.md) | [Record](versions/041-approval-signals/verification.md) |
| 042 | [Spawn an isolated named child](versions/042-spawn/README.md) | [§6.7](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#67-ownership-cancellation-and-observation) | 038 | Done | [Plan](versions/042-spawn/plan.md) | [Record](versions/042-spawn/verification.md) |
| 043 | [Competing child deadlines and cancellation](versions/043-child-deadlines/README.md) | [§6.7](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#67-ownership-cancellation-and-observation) | 042 | Done | [Plan](versions/043-child-deadlines/plan.md) | [Record](versions/043-child-deadlines/verification.md) |
| 044 | [Replayable random values](versions/044-replay-random/README.md) | [§8.2](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#82-randomness) | 030 | Done | [Plan](versions/044-replay-random/plan.md) | [Record](versions/044-replay-random/verification.md) |

### Worker and messaging

Plan 076–088 against [v0.1 at c3a1ea9](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md).
The specification defines the observable execution and recovery rules. The four transport choices are project requirements.
Keep [RFC 008](decisions/008-unified-execution.md) and [RFC 009](decisions/009-native-runner.md) in force until amended.
Today [DurableWorker](../relang-runner/src/main/java/com/relang/nodes/DurableWorker.java) lives in the runner.
The planned roles are as follows.

- Core decides the outcome of one explicit event and emits commands. Reload and inspection never advance execution.
- `relang-worker` connects Core to storage and queues. It owns durable delivery, scheduling, child creation and recovery.
- `relang-runner` executes external actions and reports outcomes. A broker redelivery alone cannot authorize another provider attempt.

Configure persistence and messaging separately. Qualify SQLite with its local queue and PostgreSQL with
each of PGMQ, Kafka and RabbitMQ. Kafka and RabbitMQ carry events and commands directly without PGMQ.
Use at-least-once delivery with durable deduplication and serialized commits per execution.
Acknowledge after durable acceptance. Publish only committed intents, using a transactional outbox across
independent systems. Keep provider outcomes uncertain until reconciled.

Start from Lemline revision `5164144630c6494f16c072b6743a430a709db23e`.
Prefer shared components and existing tests where compatible. Record why each remaining component needs
adaptation or replacement. Review Lemline BUSL-1.1 and ReLang MIT terms before sharing source.
Keep broker and framework dependencies out of Core. Use the same delivery suite for every adapter.
The adapters can be tested independently before 083 connects them to workflow execution.

| ID | Increment | Source | Requires | Status | Plan | Evidence |
| --- | --- | --- | --- | --- | --- | --- |
| 076 | [Define the worker boundary and Lemline reuse](versions/076-worker-boundary/README.md) | [§6.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#61-effect-boundary) | 044, 063, 075 | Done | [Plan](versions/076-worker-boundary/plan.md) | [Record](versions/076-worker-boundary/verification.md) |
| 077 | [Persist worker transactions in SQLite and PostgreSQL](versions/077-worker-storage/README.md) | [§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) | 076 | Done | [Plan](versions/077-worker-storage/plan.md) | [Record](versions/077-worker-storage/verification.md) |
| 078 | [Define transport contracts and shared delivery tests](versions/078-worker-messaging/README.md) | [§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) | 076, 077 | Done | [Plan](versions/078-worker-messaging/plan.md) | [Record](versions/078-worker-messaging/verification.md) |
| 079 | [Run embedded queues on SQLite](versions/079-worker-sqlite/README.md) | [§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) | 077, 078 | Done | [Plan](versions/079-worker-sqlite/plan.md) | [Record](versions/079-worker-sqlite/verification.md) |
| 080 | [Deliver through PostgreSQL and PGMQ](versions/080-worker-pgmq/README.md) | [§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) | 077, 078 | Done | [Plan](versions/080-worker-pgmq/plan.md) | [Record](versions/080-worker-pgmq/verification.md) |
| 081 | [Deliver events and commands through Kafka](versions/081-worker-kafka/README.md) | [§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) | 077, 078 | Done | [Plan](versions/081-worker-kafka/plan.md) | [Record](versions/081-worker-kafka/verification.md) |
| 082 | [Deliver events and commands through RabbitMQ](versions/082-worker-rabbitmq/README.md) | [§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) | 077, 078 | Done | [Plan](versions/082-worker-rabbitmq/plan.md) | [Record](versions/082-worker-rabbitmq/verification.md) |
| 083 | [Commit one event and its outgoing commands atomically](versions/083-worker-transitions/README.md) | [§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) | 077, 079, 080, 081, 082 | Done | [Plan](versions/083-worker-transitions/plan.md) | [Record](versions/083-worker-transitions/verification.md) |
| 084 | [Schedule durable timers and deadlines](versions/084-worker-timers/README.md) | [§6.5](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#65-timers-and-deadlines) | 083, 040 | Done | [Plan](versions/084-worker-timers/plan.md) | [Record](versions/084-worker-timers/verification.md) |
| 085 | [Connect action runners and recover uncertain requests](versions/085-worker-actions/README.md) | [§6.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#61-effect-boundary) | 084, 038, 039 | Done | [Plan](versions/085-worker-actions/plan.md) | [Record](versions/085-worker-actions/verification.md) |
| 086 | [Create and recover child executions](versions/086-worker-children/README.md) | [§6.7](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#67-ownership-cancellation-and-observation) | 085, 042, 043 | Done | [Plan](versions/086-worker-children/plan.md) | [Record](versions/086-worker-children/verification.md) |
| 087 | [Deliver typed signals through a durable inbox](versions/087-worker-signals/README.md) | [§6.6](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#66-signals) | 083, 041 | Done | [Plan](versions/087-worker-signals/plan.md) | [Record](versions/087-worker-signals/verification.md) |
| 088 | [Qualify worker recovery across all four transports](versions/088-worker-recovery/README.md) | [§9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation) | 086, 087 | Done | [Plan](versions/088-worker-recovery/plan.md) | [Record](versions/088-worker-recovery/verification.md) |

### Traversals, limits and selections

Keep input order, admission order and winner order distinct. Demonstrate a five-success quorum with three dispatch slots.

| ID | Increment | Source | Requires | Status | Plan | Evidence |
| --- | --- | --- | --- | --- | --- | --- |
| 045 | [Sequential map with suspending bodies](versions/045-immediate-map/README.md) | [§5.2](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#52-inline-lambdas) | 036, 038, 068 | Done | [Plan](versions/045-immediate-map/plan.md) | [Record](versions/045-immediate-map/verification.md) |
| 046 | [Filter and short-circuit traversals](versions/046-filter-predicates/README.md) | [§5.2](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#52-inline-lambdas) | 045 | Done | [Plan](versions/046-filter-predicates/plan.md) | [Record](versions/046-filter-predicates/verification.md) |
| 047 | [Reduce and stable sorting](versions/047-fold-sort/README.md) | [§4.3](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#43-collections) | 046 | Done | [Plan](versions/047-fold-sort/plan.md) | [Record](versions/047-fold-sort/verification.md) |
| 048 | [Limit a batch of actions](versions/048-dispatch-limit/README.md) | [§6.10](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#610-limiting-action-dispatch) | 039, 041, 042, 045 | Done | [Plan](versions/048-dispatch-limit/plan.md) | [Record](versions/048-dispatch-limit/verification.md) |
| 049 | [Combine limits across shared graphs](versions/049-overlapping-limits/README.md) | [§6.10](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#610-limiting-action-dispatch) | 048 | Not started | [Plan](versions/049-overlapping-limits/plan.md) | [Record](versions/049-overlapping-limits/verification.md) |

### Shared message-driven runtime

Plan 099–110 against [v0.1 at c3a1ea9](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md). The [088 evidence](versions/088-worker-recovery/verification.md)
covers the existing database transition and outbox design. Keep those entry points working while
testing each adapter against a common harness. Switch the distributed host in 109.

- Extract Lemline infrastructure under MIT using the [authorized reuse plan](versions/099-runtime-boundary/extraction.md).
  Share the database abstraction, migrations, repositories and SmallRye Reactive Messaging across hosts.
  Adapt Lemline's [WorkflowCommandHandler](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner/src/main/kotlin/com/lemline/runner/messaging/commands/WorkflowCommandHandler.kt) for local activities and
  [MessageHandler](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner-common/src/main/kotlin/com/lemline/runner/common/messaging/MessageHandler.kt) for publishing before acknowledgement.
  Prove each replacement against adapted Lemline tests and ReLang recovery cases before retiring the old path.
- Both hosts consume a trusted continuation, give Core one explicit event and commit the resulting
  position and intents. The consuming worker runs eligible commands through the local runner.
  Feed the outcome back as an explicit event. Acknowledge only after a durable successor,
  coordinated wait or terminal result exists. Recover without trusting state supplied by callers.
- SQLite queues, PostgreSQL with PGMQ, Kafka and RabbitMQ carry the same logical messages.
  Database queues naturally perform SQL. Broker profiles can use PostgreSQL for synchronization
  without PGMQ. Avoid a separate workflow checkpoint on every sequential transition.
- Coordinate shared ownership, future deadlines, retries, branch joins, limits, external signals,
  children and cancellation where needed. Measure queue operations separately from these writes.
  Require durable admission and effect evidence wherever transport guarantees are insufficient.
  A replayed message alone never authorizes repeating an uncertain external call.
- Before changing contracts, review [compatibility RFCs](decisions/README.md#snapshot-and-runtime-compatibility-rfcs)
  covering message authority, storage, crash windows and replay. Preserve [§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) and [§9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation).
  Keep the existing safe path for any profile until fencing and recovery are demonstrated.
  Record additional storage and its justification in 110.

| ID | Increment | Source | Requires | Status | Plan | Evidence |
| --- | --- | --- | --- | --- | --- | --- |
| 099 | [Extract the shared execution loop and Lemline database layer](versions/099-runtime-boundary/README.md) | [§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) | 088, 049 | Not started | [Plan](versions/099-runtime-boundary/plan.md) | [Record](versions/099-runtime-boundary/verification.md) |
| 100 | [Extract SmallRye messaging and encode trusted continuations](versions/100-continuation-envelope/README.md) | [§3.4](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#34-code-and-snapshot-compatibility) | 099 | Not started | [Plan](versions/100-continuation-envelope/plan.md) | [Record](versions/100-continuation-envelope/verification.md) |
| 101 | [Adapt Lemline’s SmallRye SQLite connector for atomic handoff](versions/101-runtime-sqlite/README.md) | [§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) | 100 | Not started | [Plan](versions/101-runtime-sqlite/plan.md) | [Record](versions/101-runtime-sqlite/verification.md) |
| 102 | [Adapt Lemline’s SmallRye PGMQ connector for atomic handoff](versions/102-runtime-pgmq/README.md) | [§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) | 101 | Not started | [Plan](versions/102-runtime-pgmq/plan.md) | [Record](versions/102-runtime-pgmq/verification.md) |
| 103 | [Reuse Lemline’s SmallRye Kafka integration for fenced handoff](versions/103-runtime-kafka/README.md) | [§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) | 101 | Not started | [Plan](versions/103-runtime-kafka/plan.md) | [Record](versions/103-runtime-kafka/verification.md) |
| 104 | [Reuse Lemline’s SmallRye RabbitMQ integration for confirmed delivery](versions/104-runtime-rabbit/README.md) | [§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) | 101 | Not started | [Plan](versions/104-runtime-rabbit/plan.md) | [Record](versions/104-runtime-rabbit/verification.md) |
| 105 | [Reuse Lemline activity execution in the consuming worker](versions/105-runtime-activities/README.md) | [§6.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#61-effect-boundary) | 102, 103, 104 | Not started | [Plan](versions/105-runtime-activities/plan.md) | [Record](versions/105-runtime-activities/verification.md) |
| 106 | [Reuse Lemline scheduling for parked waits and delayed retries](versions/106-runtime-scheduling/README.md) | [§6.5](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#65-timers-and-deadlines) | 105 | Not started | [Plan](versions/106-runtime-scheduling/plan.md) | [Record](versions/106-runtime-scheduling/verification.md) |
| 107 | [Reuse Lemline fork repositories for distributed joins and limits](versions/107-runtime-branches/README.md) | [§6.4](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#64-composition) | 105, 049 | Not started | [Plan](versions/107-runtime-branches/plan.md) | [Record](versions/107-runtime-branches/verification.md) |
| 108 | [Reuse parent and listener repositories for child and signal coordination](versions/108-runtime-correlations/README.md) | [§6.6](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#66-signals) | 106, 107 | Not started | [Plan](versions/108-runtime-correlations/plan.md) | [Record](versions/108-runtime-correlations/verification.md) |
| 109 | [Switch relang-worker to shared database and SmallRye components](versions/109-runtime-worker/README.md) | [§9.3](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#93-policy-visibility) | 108 | Not started | [Plan](versions/109-runtime-worker/plan.md) | [Record](versions/109-runtime-worker/verification.md) |
| 110 | [Qualify reused infrastructure across four transports and both hosts](versions/110-runtime-qualification/README.md) | [§9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation) | 109 | Not started | [Plan](versions/110-runtime-qualification/plan.md) | [Record](versions/110-runtime-qualification/verification.md) |

### Durable local runtime

Plan 089–098 against [v0.1 at c3a1ea9](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md). Command names, UUIDv7 and SQLite are host choices.
Keep [one-event commits](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) and [matching-build recovery](decisions/004-matching-build.md).
The [worker matrix](versions/088-worker-recovery/verification.md#recovery-matrix) covers database workers.
It does not establish a default local runtime. Check the [installed launchers](../README.md#choose-a-command) on the implementation branch.

- Each `relang program.re` starts a fresh execution. An explicit `--id` must be unused.
  Resolve `resume`, `list`, `inspect` and `cancel` within one local store. A filename is display metadata.
  Proposed location is `.relang/` under the invocation directory with an explicit store override.
- Persist the immutable program and recoverable start before publishing the ID and before any effects.
  A restart requires `relang resume ID`. Loading data alone never steps Core.
  Resume drives local work until completion or a documented external blocker.
- Embed the [qualified runtime](versions/110-runtime-qualification/README.md) with the extracted database module and SmallRye SQLite connector. Scope each foreground worker to one execution tree.
  [RFC 034](decisions/034-worker-transitions.md) binds one module per deployment.
  Resolve isolation of multiple programs and root-specific scheduling in a reviewed
  [storage RFC](decisions/README.md#snapshot-and-runtime-compatibility-rfcs) before implementation.
  Keep broker dependencies out of Core and the local installation independent of broker services.
- Introduce the local mode explicitly during development. Switch the JVM default in 096 and
  qualify native parity in 097–098. Preserve the explicit-event file interface of
  [075](versions/075-explicit-cli-events/README.md), the queue listener and the binary step interface.
  No changes to guest syntax, event tags or cross-version guarantees are implied.

| ID | Increment | Source | Requires | Status | Plan | Evidence |
| --- | --- | --- | --- | --- | --- | --- |
| 089 | [Register durable local executions in SQLite](versions/089-local-start/README.md) | [§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) | 110, 075 | Not started | [Plan](versions/089-local-start/plan.md) | [Record](versions/089-local-start/verification.md) |
| 090 | [Resume by ID with exclusive execution ownership](versions/090-local-resume/README.md) | [§3.4](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#34-code-and-snapshot-compatibility) | 089 | Not started | [Plan](versions/090-local-resume/plan.md) | [Record](versions/090-local-resume/verification.md) |
| 091 | [List and inspect local executions without advancing them](versions/091-local-observation/README.md) | [§9.4](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#94-runtime-diagnostics) | 090, 073, 072 | Not started | [Plan](versions/091-local-observation/plan.md) | [Record](versions/091-local-observation/verification.md) |
| 092 | [Drive local timers and deadlines automatically](versions/092-local-timers/README.md) | [§6.5](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#65-timers-and-deadlines) | 090, 106 | Not started | [Plan](versions/092-local-timers/plan.md) | [Record](versions/092-local-timers/verification.md) |
| 093 | [Run configured actions and reconcile uncertain attempts](versions/093-local-actions/README.md) | [§6.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#61-effect-boundary) | 092, 105 | Not started | [Plan](versions/093-local-actions/plan.md) | [Record](versions/093-local-actions/verification.md) |
| 094 | [Recover child executions and external waits locally](versions/094-local-workflows/README.md) | [§6.6](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#66-signals) | 093, 108 | Not started | [Plan](versions/094-local-workflows/plan.md) | [Record](versions/094-local-workflows/verification.md) |
| 095 | [Cancel a running or interrupted execution by ID](versions/095-local-cancel/README.md) | [§6.7](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#67-ownership-cancellation-and-observation) | 094, 091 | Not started | [Plan](versions/095-local-cancel/plan.md) | [Record](versions/095-local-cancel/verification.md) |
| 096 | [Make SQLite the default for JVM script runs](versions/096-local-default/README.md) | [§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) | 095 | Not started | [Plan](versions/096-local-default/plan.md) | [Record](versions/096-local-default/verification.md) |
| 097 | [Package the durable runtime for the native interpreter](versions/097-local-native/README.md) | [§3.4](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#34-code-and-snapshot-compatibility) | 096, 064 | Not started | [Plan](versions/097-local-native/plan.md) | [Record](versions/097-local-native/verification.md) |
| 098 | [Qualify durable local execution across crashes](versions/098-local-recovery/README.md) | [§9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation) | 097 | Not started | [Plan](versions/098-local-recovery/plan.md) | [Record](versions/098-local-recovery/verification.md) |

### Selections

| ID | Increment | Source | Requires | Status | Plan | Evidence |
| --- | --- | --- | --- | --- | --- | --- |
| 050 | [Select earliest successes](versions/050-success-quorum/README.md) | [§6.8](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#68-selecting-from-a-list) | 049 | Not started | [Plan](versions/050-success-quorum/plan.md) | [Record](versions/050-success-quorum/verification.md) |
| 051 | [Select against an evolving snapshot](versions/051-predicate-selection/README.md) | [§6.8](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#68-selecting-from-a-list) | 044, 050 | Not started | [Plan](versions/051-predicate-selection/plan.md) | [Record](versions/051-predicate-selection/verification.md) |

### Explicit compensation

Start with one operation, then test graph sharing, multiple corrections and protected winners. Keep unresolved cases out of supported programs.

| ID | Increment | Source | Requires | Status | Plan | Evidence |
| --- | --- | --- | --- | --- | --- | --- |
| 052 | [Correct one registered success](versions/052-single-compensation/README.md) | [§6.9](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#69-explicit-compensation) | 042, 045 | Not started | [Plan](versions/052-single-compensation/plan.md) | [Record](versions/052-single-compensation/verification.md) |
| 053 | [Correct shared graphs and late successes](versions/053-graph-compensation/README.md) | [§6.9](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#69-explicit-compensation) | 043, 050, 052 | Not started | [Plan](versions/053-graph-compensation/plan.md) | [Record](versions/053-graph-compensation/verification.md) |
| 054 | [Compensate only losing paths](versions/054-protected-winners/README.md) | [§6.9](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#69-explicit-compensation) | 053 | Not started | [Plan](versions/054-protected-winners/plan.md) | [Record](versions/054-protected-winners/verification.md) |
| 055 | [Preserve every corrective error](versions/055-correction-lists/README.md) | [§6.9](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#69-explicit-compensation) | 053 | Not started | [Plan](versions/055-correction-lists/plan.md) | [Record](versions/055-correction-lists/verification.md) |

### Decisions needed for full compensation

These rows depend on the [open design questions](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/design-decisions.md#integration-checklist). Record each resolution and its target revision in the corresponding plan before unblocking it.

| ID | Increment | Source | Requires | Status | Plan | Evidence |
| --- | --- | --- | --- | --- | --- | --- |
| 056 | [Coordinate overlapping registrations](versions/056-composite-registrations/README.md) | [§6.9](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#69-explicit-compensation) | 055 | Blocked | [Plan](versions/056-composite-registrations/plan.md) | [Record](versions/056-composite-registrations/verification.md) |
| 057 | [Protect a winning selection](versions/057-selection-protection/README.md) | [§6.9](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#69-explicit-compensation) | 051, 054 | Blocked | [Plan](versions/057-selection-protection/plan.md) | [Record](versions/057-selection-protection/verification.md) |
| 058 | [Reconcile effects after a child timeout](versions/058-late-child-effects/README.md) | [§6.7](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#67-ownership-cancellation-and-observation) | 053 | Blocked | [Plan](versions/058-late-child-effects/plan.md) | [Record](versions/058-late-child-effects/verification.md) |

### Offline replay

Review the history RFC before 074. Source work in 059 can proceed independently while replay is blocked.

| ID | Increment | Source | Requires | Status | Plan | Evidence |
| --- | --- | --- | --- | --- | --- | --- |
| 074 | [Replay recorded executions offline](versions/074-offline-replay/README.md) | [§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) | 055, 073 | Blocked | [Plan](versions/074-offline-replay/plan.md) | [Record](versions/074-offline-replay/verification.md) |

### Migration and release readiness

Source work can proceed while decisions are pending. Full readiness requires the three compensation decisions, verified offline replay and a single verified candidate.

| ID | Increment | Source | Requires | Status | Plan | Evidence |
| --- | --- | --- | --- | --- | --- | --- |
| 059 | [Complete the source migration](versions/059-source-migration/README.md) | [§3.4](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#34-code-and-snapshot-compatibility) | 014, 024, 047, 051, 054, 055 | Not started | [Plan](versions/059-source-migration/plan.md) | [Record](versions/059-source-migration/verification.md) |
| 060 | [Verify v0.1 end to end](versions/060-v01-readiness/README.md) | [§11](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#11-short-canonical-example) | 056, 057, 058, 059, 074, 098 | Not started | [Plan](versions/060-v01-readiness/plan.md) | [Record](versions/060-v01-readiness/verification.md) |

## Every increment

For each language change, plan the relevant diagnostics, explanations and editor actions with the feature.
Test warning and silence pairs, precise CLI and LSP spans and the installed editor experience.
For actionable suggestions verify the document version and current text before applying an edit.
Leave choices that change evaluation, error handling or conversion to the author.
Include effects and suspension in 030, handle types in 031–036, lambda types in 045–047,
ineffective limits in 048–049 and outstanding compensation paths in 052–058.

Apply the [Definition of Done](../AGENTS.md#definition-of-done) to the entire working language
at each step. Expand the selected plan, as in [001](versions/001-duration-minutes/plan.md), with concrete
fixtures, affected paths and missing checks before implementation. The following checks apply
to every plan. A feature passes only when the previous corpus and its new cases pass together.
Use the [scenario assignments](audits/roadmap-v0.1/1a2bbc0/coverage.md#recovery-and-decision-scenarios)
at each listed increment. Also run [067-D1](versions/067-positional-names/plan.md) for positional names and [068-R1](versions/068-compound-assignment/README.md#acceptance) for recovery after an inner write. Record a case ID, host, command, expected and actual observation
and report path in its verification record. A missing required case keeps the increment open.
Document each contract discrepancy, owner and reviewed disposition in development records.
Plan native cases alongside JVM cases. Run the native cases through `$native` on demand
and through `verifyRelease` before publishing a release. Record which hosts ran each case.

| Boundary | Required evidence at the same revision |
| --- | --- |
| Source to execution | Add valid, invalid, boundary and regression cases to [conformance](../conformance). Verify production ReLang.g4, parsing, lookup, type and effect checks, lowering, bytecode, execution, diagnostics and source spans. The separate target grammar test covers parsing only. |
| Recovery | Suspend inside the changed expression or around a value it produces. Restart in a fresh process, compare saved operands, aliases, effect counts and order. Exercise compatibility rejection before effects and both sides of each affected commit boundary. |
| Native and compiler | For on-demand and release verification, compare the JVM with an external step-library consumer, the native interpreter and an actual program built with relangc. Exercise the new construct directly. A generic smoke sample alone leaves that case open. |
| Runner | Drive deterministic success, failure and restart through the JVM step API and DurableWorker. On demand and before release, repeat through [ReferenceRunner](../experiments/native-runtime/ReferenceRunner.java). Check correlation, outbox commit before send and exactly one incoming event per transition. For pure cases prove no commands. Add missing protocol support in the owning feature before promising it. |
| Editors | Test the shared diagnostic and relevant hover, hints and safe edits over LSP, UTF-16 ranges, TextMate scopes, installed VSIX and packaged IntelliJ host. A missing required surface stays open. |
| Documentation | Plan and deliver the affected [Writerside Language Guide](../relang-docs/AGENTS.md#language-guide) chapters and host references with each change. Record rule-to-section links, reviewed examples, limitations, affected READMEs and a real Writerside build. Keep future-only syntax in development plans. |
| Completion | Run `./gradlew --continue verifyFast` during development and `./gradlew --continue verifyAll` on the candidate. Inspect [task coverage](../gradle/verification.gradle), actual reports, packaging and any extra scenarios. Record revision, commands, results, skips and justified exclusions. Update LANGUAGE, both compliance views, changelog, dashboard and this tracker together on verified delivery. |

### Compatibility across steps

- During pre-release development, update examples and regression fixtures in place.
  Skip migration guides, fallback builds and comparisons with older versions unless
  explicitly requested or required by the active contract in [AGENTS.md](../AGENTS.md).
  Preserve historical evidence. Test current-build recovery and safe rejection of invalid state.
- Keep one evolving dialect. Record changes to syntax, typing, observable behavior and
  persisted state separately. A worker, file extension or keyword must never silently
  select different semantics.
- In 002 reject absence in required slots and allow `as Float` for proven Int operands.
  Require explicit conversions for typed slots and calls in 005, strict arithmetic
  in 013 and comparisons in 022.
  Until each switch, retain and test the preceding behavior in the remaining contexts.
  Safe numeric operations in 014 require matching types. Time operations use the distinct signatures in §4.1. Checked Float-to-Int conversion
  and optional casts in 023 require the panic path in 013. Keep each saved numeric type.
- Migrate record, variant and signal construction by field name in 016. Preserve source
  evaluation order. Keep braces for declarations, bindings and lambdas. The positional
  warning starts on calls in 005. Apply the exact-name exemption from 067 to each new callable surface.
- Migrate reassigned locals to `var` in 006 and top-level scripts to named functions from 008.
  Remove source-less unwrap failures in 026. Change await grouping in 027, migrate failure
  propagation to `catch return` in 028 and reserve postfix `!` for optionals in 029.
  Record the legacy sibling reason until 035. Review shared operands and cases where the
  caller is suspended elsewhere before 034–035 change automatic cancellation. In those
  cases a later cancellation can affect another consumer or arrive after a signal was used.
  Reject unsupported combinations with a clear diagnostic until their row is delivered.
  In particular, keep the three unresolved compensation cases out of supported programs.
  If a narrower feature cannot exclude them safely, keep that feature open too.
- For changes to a persisted format, runtime tag or compatibility invariant, follow the
  [reviewed RFC process](decisions/README.md#snapshot-and-runtime-compatibility-rfcs).
  Keep exact builds and bindings for open executions and surviving operations. A source rewrite
  grants no permission to restore under new code. Test refusal, preserved state and rollback.
- Treat the guide-specific adapters as examples beyond the required typed binding boundary.
  The plan uses local payments and HTTP fixtures. Additional gRPC, OpenAPI, shell and container
  integrations need separate scope if selected. Keep [§12 exclusions](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#12-out-of-scope-in-v01)
  explicit, including general migration, panic repair, lazy creation, shared correction limits,
  streaming, source retry syntax, first-class functions, user generics and overloads.
  060 assesses readiness. It performs no automatic publication or tagging.

### Evidence by execution mode

The [000 host inventory](LANGUAGE.md) is the starting contract. Verify its existing limitations
explicitly until their owning increment. A supported feature must work through the actual host.
These checks belong in the increment that introduces the behavior.

| First use | Evidence to collect |
| --- | --- |
| 001–007 | Compare stored values and exact printed results. Assert no unexpected commands for pure inputs. Supply values through the external ABI and run feature-specific compiled samples. Check installed editor behavior and tokenization. |
| 008–010 | Run named entry points from a relocated executable, preserve all source bytes, then restore a suspended import. Check code and format before executing any outbox handler. |
| 011–013 | Commit one event with the resumed computation. Keep a durable outbox independent of the closed owner. Drive native and compiled steps with a deterministic event source. |
| 061–063 | Compare event traces across hosts, inject failures at commit and publication, and verify core runs without runner classes. |
| 066 | Reject manual checkpoints and unbound helper calls. Verify automatic recovery with real operations before exposing the native and Python APIs. |
| 064–065 | Drive both APIs from C and Python against one library. Compare JVM traces and recover interrupted deliveries across process restarts. |
| 014–025 | Exercise suspended casts, constructor arguments and defaults. Compare numeric alternatives and named fields after restoration. Reject mixed operations before any dispatch. |
| 067–068 | Compare diagnostic groups and source spans. Resume a compound update in a fresh process with a duplicate reply and verify one logical write. |
| 026–036 | Exercise the live failure producers and new encodings. Drive action withdrawals through the external runner in 033, managed receive withdrawals through DurableWorker, and external composite waits from 034. |
| 072–073 | Compare ordered traces with committed batches. Verify read-only inspection on interrupted and active stores. |
| 075 | Require an explicit Start and one event per subsequent CLI transition. Check overdue timers, buffered signals and retained inputs never advance on load. |
| 037–043 | Provide linked actions, timer events in 040 before lost-response tests in 038, then typed signal events in 041 and child creation and reports in 042. Repeat managed tests through the external runner at each extension. |
| 076–088 | Compare committed traces under redelivery, restart and competing consumers across SQLite, PGMQ, Kafka and RabbitMQ. |
| 099–110 | Compare committed traces, provider effects and coordination costs under redelivery and process loss on all four transports. |
| 089–098 | Compare new starts, source-free resume, read-only queries and durable cancellation across process loss. Verify automatic action and timer events on JVM and native installations. |
| 045–055 | Restore traversal progress, reservations, winner identities and corrections in each affected format. Test warning and silence pairs over CLI and LSP, including transitive effects. |
| 074 | Compare recorded and recomputed outcomes with publishers disconnected. Reject incomplete or incompatible histories. |

Use the [snapshot RFC procedure](decisions/README.md#snapshot-and-runtime-compatibility-rfcs)
before changing each affected protocol. Record which process actually resumed the program.
Distinguish a mixed-process transfer from native or standalone completion. For IntelliJ, exercise
the packaged plugin's declared TextMate, delimiter and folding features. Exercise language-server
features over the wire and in VS Code. Document any missing required capability as an open check.

## Selection rules

- Reserve 000 for the baseline. Assign subsequent increments permanent, zero-padded numeric IDs.
  Reorder rows without renumbering. Link planned entries to their scope as soon as the plan exists.
- Use **Not started**, **In progress**, **Blocked** or **Done**. Record blockers and their resolution
  in the increment plan. Planning alone leaves the status unchanged.
- Until 000 passes the [Definition of Done](../AGENTS.md#definition-of-done), report it as the prerequisite
  for both named and automatic feature implementation. Planning and analysis remain available.
  Never start it implicitly. Then resume an active eligible increment before selecting the first
  unblocked unfinished row whose dependencies have verified completion.
- Check for missing dependencies, cycles, stale evidence and later regressions. If no entry qualifies,
  explain why. An empty queue does not prove complete specification coverage.
- Record external requirement or ticket IDs as references. All progress updates belong in this directory.
