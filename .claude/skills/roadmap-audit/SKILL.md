---
name: roadmap-audit
description: Audit the ReLang development roadmap against pinned specifications, current implementation and delivery evidence. Use for requirement coverage, dependency simulation and independent reviews. Repair planning records only on explicit request.
---

# Audit the route to a working release

Run from the repository root. Read AGENTS.md and [development status](../../../development/README.md).
Use `$roadmap` for sequencing new work and `$dev-status` for a status query.

| Invocation | Scope |
| --- | --- |
| `$roadmap-audit` | Read-only structural check and review of the requested scope, by default the roadmap. Return findings in chat. |
| `$roadmap-audit full` | Read-only full review with independent agents and a fresh challenge pass. |
| `$roadmap-audit fix` | Full review, repair confirmed planning defects, write audit evidence and recheck. |

Respect an explicit read-only restriction even in fix mode. Keep **all of specs/** strictly
read-only, including Git operations, scripts, drafts, symlinks and delegated work. Follow
the root fingerprint and commit checks for any writes. Never run baseline, implement the
language, modify historical evidence, publish or update a PR as a side effect.

## Establish the inputs

1. Record the reviewed revision, any local changes, planning version and full specification
   commit. Resolve the pin with `git rev-parse --verify --end-of-options '<pin>^{commit}'`.
   Read the pinned tree with `git ls-tree -r --name-only <pin> -- specs/v0.1` and
   `git show <pin>:specs/v0.1/README.md`. A missing pin blocks claims against it.
   Use `$spec-diff` for drift. Keep proposals and uncommitted drafts separate.
2. Run `python3 -B .claude/skills/roadmap-audit/scripts/check.py` (Python 3.10+).
   Inspect links, pins, dashboard, changelog, dates, actual commands, test evidence,
   missing scopes and regressions manually too. A structurally valid graph can still
   omit prerequisites. Only the [roadmap](../../../development/ROADMAP.md) owns status.
3. Use LANGUAGE, COMPLIANCE, verified increment records, production sources and tests to
   reconstruct the starting behavior. Distinguish managed execution, file execution and the
   external step library. A parser fixture cannot establish an executable feature.

## Full review

Assign separate read-only reviewers the same inputs and withhold each other's findings.
Use successive waves if needed. If independent review is unavailable, state which checks
were self-reviewed or remain open. Give each reviewer a precise responsibility.

1. Inventory every file at the pin. Trace each normative rule, grammar production,
   failure invariant and validated decision to an observable test, an explicit deferral
   or a gap. Classify guides, governance references and historical tickets separately.
2. Check both row order and each row's transitive prerequisites in isolation, including
   alternative valid orders, blocked dependencies and the final release closure.
3. Simulate intermediate syntax, grouping, types, inference and current example coverage.
   Apply the pre-release rule in AGENTS.md when evaluating older plans.
4. Trace feasibility through parser, resolver, checker, bytecode, runtime and diagnostics.
5. Test the design against one event per transaction, recovery, cancellation, stale writers,
   command publication, uncertain delivery and snapshot compatibility.
6. Check external native consumers, compiled executables, LSP, TextMate, packaged editors,
   runnable documentation and real host limitations.
7. Check acceptance criteria, missing negative or boundary tests, commands and evidence
   against the full root Definition of Done.
8. Challenge granularity, redundant work, unnecessary dependencies and temporary designs.

For **every increment**, identify what works before and after it and the first example that
would fail. Walk through a pure calculation, timed approval, payment, batch HTTP, child
execution, compensation and a crash during an external action. Track the earliest usable
step, commands, replies, observable results and failure paths. Label simulations explicitly.
Have fresh reviewers try to disprove proposed findings and corrections with counterexamples.

## Findings and repairs

Report P0 for an impossible or unsafe path, P1 for missing required behavior, dependency
or evidence, P2 for avoidable rework or weak decomposition and P3 for clarity. Give each
finding an ID, affected increments, reproducible example, sources, impact, proposed
correction, disposition and verification. Record coverage gaps and false positives.

In fix mode, correct the source of each confirmed issue in development records, preserving
IDs, completion history and prior results. Update dependencies, scope, plans, compliance
and dashboard together as needed. Keep genuine design decisions open and identify the
first affected step. Use the reviewed RFC process for proposed compatibility changes.
Write or extend dated records under `development/audits/roadmap-<version>/` with README,
findings, coverage, dependencies and verification Markdown files. Keep them historical.
Re-run affected simulations, graph checks and independent challenge after repairs.
Repeat for new P0/P1 findings until cleared or report the concrete unresolved decision,
missing evidence or external blocker. Never count future tests as passing.
