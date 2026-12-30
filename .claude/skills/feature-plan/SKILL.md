---
name: feature-plan
description: Plan one ReLang increment by ID, name or next. Define acceptance cases, dependencies, implementation order and verification without implementing the change.
---

# Plan one increment and document coverage

Map each user-visible rule to a [Writerside chapter](../../../relang-docs/AGENTS.md#language-guide), reader question and example with an expected outcome. Include related chapters and host-specific limits. Explain any exclusion.

## Resolve scope before writing

Use [roadmap selection rules](../../../development/ROADMAP.md#selection-rules) for
`next`, names, stable IDs and dependencies. Treat external tickets as references.
Follow [repository protections](../../../AGENTS.md#specification-protection).
Never edit `specs/`, start 000, implement code or change completion status.

- For analysis only, an unassigned feature or ambiguous selection, return the plan
  or blocker in chat. Preserve historical plans.
- For queued IDs awaiting integration, prepare acceptance cases and scope questions
  only. Identify the unmet prerequisites.
- For an assigned future increment, reuse `development/versions/NNN-slug/` and
  the structure of 000. Compare the existing plan with the pin, decisions and
  current implementation. Fill gaps while preserving completed items and evidence.
  Initialize `verification.md` as Not run only if missing. Link records from the roadmap.

## Define observable outcomes in README.md

Record the full specification commit, target version, requirement references,
dependencies, exclusions, affected consumers and intended behavior change. Separate
local drafts from the committed pin. Apply the pre-release rule in AGENTS.md.

Give minimal valid, invalid and boundary programs with expected values or diagnostic
ranges. Include command and event traces where applicable. For suspension, specify
the partially evaluated state, snapshot impact and expected fresh-process result.
For example, count an effect before suspension and require the count to remain one
after restoration.

## Order executable tasks in plan.md

Trace the nearest construct through concrete files and tests. Map each
[Definition of Done](../../../AGENTS.md#definition-of-done) item to a change,
a verification-only check or a justified exclusion. For each task identify the
case, affected files, focused command, expected result and blockers.

Start with the unblocked case that resolves the most uncertainty. Preserve passing
coverage. Identify shared file owners and decisions needing early review. Include
documentation and full verification for each increment. List native cases separately
for on-demand, range-end and release checks.

## Implementation readiness

Before handing off, confirm scope and exclusions, dependencies, affected consumers,
persistence and compatibility impact, and the disposition of blocking decisions.
Require a first executable case with an expected result, nearby code or test and
a focused command. Return the case and command, or identify the missing decision
or evidence. Keep affected work blocked until resolved. If the scope cannot
deliver a usable increment, propose a coherent split with dependencies.
