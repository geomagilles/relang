---
name: feature-plan
description: Plan one ReLang feature by name, roadmap ID or next. Use for impact analysis and acceptance criteria without implementing the change.
---

# Plan one increment and document coverage

Map each user-visible rule to a [Writerside chapter](../../../relang-docs/AGENTS.md#language-guide), reader question and example with an expected outcome. Include related chapters and host-specific limits. Explain any exclusion.

Use `development/ROADMAP.md` for IDs, names and dependencies. For `next` follow its selection
rules. Resolve external ticket IDs as references only. Never edit `specs/` or start 000.
For analysis-only requests, unassigned features or an unresolved selection, return the plan or blocker
in chat without creating a milestone. Keep code, completion status and historical plans unchanged.
When a user queues several increments, prepare acceptance cases and scope questions for later
IDs before their prerequisites are integrated. Mark the outstanding dependencies and keep the work
at the planning stage.

For an assigned future increment create or update `development/versions/NNN-slug/README.md` and
`plan.md` following the structure of 000. Initialize `verification.md` as Not run only if missing.
Link the files from the roadmap. Preserve completed checklist items and existing evidence. Record
the full specification commit, target version, requirement references, dependencies and exclusions in
the README. Separate local drafts from the committed pin. Put acceptance examples there and concrete
ordered work, test commands and blockers in the plan. Follow root specification protection checks.

1. State the observable change, non-goals, affected consumers and exact specification references.
2. Supply minimal valid, invalid and boundary programs with expected values or diagnostic ranges. Apply the pre-release rule in AGENTS.md when an older plan asks for migrations or archived builds. Include command and event traces when relevant.
3. Trace the nearest existing construct through concrete files and tests. Map each Definition of Done item to a change, a verification-only check or a justified exclusion.
4. Identify suspension points, intermediate values to preserve, snapshot impact and restart cases. Specify how to detect repeated effects.
5. Order the work by dependency, reproducing gaps first and retaining passing coverage. Identify shared files that need one owner and design decisions that can be reviewed early. Give focused commands for iteration and end with standard full verification. List native cases separately for on-demand and release verification.

If the scope cannot leave a usable language increment, propose a smaller coherent split and explain dependencies.
