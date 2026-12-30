---
name: compliance
description: Audit ReLang feature coverage across components and report evidence and gaps. Use for read-only baseline or feature reviews.
---

# Audit current behavior and documentation coverage

For documentation, assess [Language Guide coverage](../../../relang-docs/AGENTS.md#language-guide) separately from the build. Link the section that explains each behavior. Passing examples alone leave completeness unverified.

Scope to the named construct or the entire repository. Keep `specs/` strictly read-only.
Compare `development/LANGUAGE.md` and both tables in `development/COMPLIANCE.md` with observed
behavior and pinned target requirements. Report component compliance and target coverage separately.
An unmeasured denominator yields unknown coverage. Return findings in chat without modifying records.
The calling baseline or feature workflow owns any record updates.

1. Trace grammar alternatives in `relang-core/src/main/antlr/com/relang/parser/ReLang.g4` through typing, bytecode lowering and emission, execution and state handling. Include built-ins, CLI and host behavior outside the grammar.
2. Compare tests, examples, READMEs and editor support. Check `specs/v0.1/README.md` and linked decisions for intent. Keep future-only constructs separate from regressions. Record conflicting evidence explicitly.
3. Classify each construct as supported, partial, broken, planned or obsolete. Require evidence of supersession before calling something obsolete. Include a minimal example and limitations.
4. Build a matrix with one row per behavior and one column per relevant Definition of Done check. Separate JVM, library, interpreter, compiled program, runner, LSP, TextMate, both editors and docs.
5. Use `verify` to obtain scoped evidence when execution is permitted. Link each result to a test case and command or revision-specific report.

Cross-reference applicable ReqIDs in `specs/v0.1/conformance/conformance-matrix-v0.1.csv`. Preserve its governance statuses per `02-conformance-matrix.md`. A historical done or waived requirement cannot establish a current component pass. Report conflicts with revision-specific results.

Use PASS for demonstrated success, FAIL for observed mismatches, PARTIAL for incomplete coverage, BLOCKED for an identified obstacle, UNVERIFIED for missing evidence and N/A for a justified exclusion. Preserve failures even if other cases pass.

Prioritize gaps by user impact and dependencies. Include reproducers, expected versus actual results and the smallest check that would close each gap.
