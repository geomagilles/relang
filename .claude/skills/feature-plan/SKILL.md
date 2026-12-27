---
name: feature-plan
description: Plan one ReLang feature by name, roadmap ID or next. Use for impact analysis and acceptance criteria without implementing the change.
---

# Plan one increment

Use `development/ROADMAP.md` for IDs, names and dependencies. For `next` follow its selection
rules. Resolve external ticket IDs as references only. Never edit `specs/` or start 000.
For analysis-only requests, unassigned features or an unresolved selection, return the plan or blocker
in chat without creating a milestone. Keep code, completion status and historical plans unchanged.

For an assigned future increment create or update `development/versions/NNN-slug/README.md` and
`plan.md` following the structure of 000. Initialize `verification.md` as Not run only if missing.
Link the files from the roadmap. Preserve completed checklist items and existing evidence. Record
the full specification commit, target version, requirement references, dependencies and exclusions in
the README. Separate local drafts from the committed pin. Put acceptance examples there and concrete
ordered work, test commands and blockers in the plan. Follow root specification protection checks.

1. State the observable change, non-goals, compatibility risks and exact specification references.
2. Supply minimal valid, invalid and boundary programs with expected values or diagnostic ranges. Include command and event traces when relevant.
3. Trace the nearest existing construct through concrete files and tests. Map each Definition of Done item to a change, a verification-only check or a justified exclusion.
4. Identify suspension points, intermediate values to preserve, snapshot impact and restart cases. Specify how to detect repeated effects.
5. Order the work by dependency, reproducing gaps first and retaining passing coverage. Give actual test commands where available and name missing checks to add. End with standard full verification. List native cases separately for on-demand and release verification.

If the scope cannot leave a usable language increment, propose a smaller coherent split and explain dependencies.
