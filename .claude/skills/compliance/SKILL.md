---
name: compliance
description: Audit ReLang behavior and target coverage for an increment, construct or the repository. Return read-only findings and gaps without changing records.
---

# Audit current behavior and documentation coverage

For documentation, assess [Language Guide coverage](../../../relang-docs/AGENTS.md#language-guide) separately from the build. Link the section that explains each behavior. Passing examples alone leave completeness unverified.

## Establish scope and evidence

For an ID, read its pinned requirements, acceptance cases and dated verification.
For a construct, trace the named behavior. In every scope, include applicable built-ins,
CLI and host behavior outside the grammar. Keep `specs/` strictly read-only.
Return findings in chat. The calling workflow owns record updates.

1. Compare `development/LANGUAGE.md` and both `development/COMPLIANCE.md` tables
   with the implementation. Trace relevant alternatives in
   `relang-core/src/main/antlr/com/relang/parser/ReLang.g4` through typing, lowering,
   emission, execution and state handling. Check tests, examples, READMEs and editors.
2. Check the pinned `specs/v0.1/README.md`, linked decisions and ReqIDs in
   `specs/v0.1/conformance/conformance-matrix-v0.1.csv`. Preserve governance statuses
   under `02-conformance-matrix.md`. A historical done or waived entry cannot
   establish a current component pass.
3. Match each result to a case, consumer, revision and command or report.
   During implementation or delivery, evaluate supplied evidence only. Return
   gaps and the smallest closing checks to the caller without launching builds.
   For standalone audits, use scoped `$verify` only when execution is permitted
   and evidence is missing. Keep all records unchanged. A JVM pass leaves
   deferred native execution UNVERIFIED.

## Evidence statuses

| Status | Required evidence |
| --- | --- |
| PASS | Demonstrated success for this case and consumer |
| FAIL | Observed mismatch, preserved even when other cases pass |
| PARTIAL | Some required cases covered, with gaps identified |
| BLOCKED | A specific obstacle prevents verification |
| UNVERIFIED | No applicable evidence |
| N/A | Justified exclusion |

## Report the audit

Lead with gaps ordered by impact and dependencies. Include minimal reproducers,
expected and observed behavior, conflicting evidence and the smallest closing check.
Classify constructs as supported, partial, broken, planned or obsolete. Distinguish
future-only behavior from regressions and require proof of supersession for obsolete items.

Show one row per behavior and one column per relevant Definition of Done check.
Separate JVM, library, interpreter, compiled program, runner, LSP, TextMate, both
editor hosts and documentation. Report current component compliance separately
from target coverage. Leave coverage unknown when the denominator is unmeasured.
