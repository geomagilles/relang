---
name: roadmap
description: Build or review a dependency-ordered ReLang implementation roadmap from the v0.1 specification. Also handles status and next-feature queries.
---

# Sequence complete language increments

Read `specs/README.md`, `specs/v0.1/README.md`, the canonical specification and applicable decisions. Treat `specs/hors-v0.1/` as background. Compare each requirement with the current inventory, compliance matrix and tests. Flag unknowns when evidence is missing.

Inspect `specs/v0.1/Plan/README.md`, its S1–S11 phases, governance and tickets. Preserve their IDs and trace
each smaller increment to its parent. Reuse an existing progress tracker. If a separate incremental roadmap
is requested, use `development/roadmap.md` and link to those sources. Treat phase targets as planned until verified.

- **Generate or update** the roadmap only when requested. Preserve stable IDs and completed history. Reserve 000 for functional baseline verification. Import its evidence from `development/language-inventory.md` when creating a tracker. Map each requirement to existing evidence or a milestone. Split large features into increments with independently usable syntax and observable outcomes. Include migration steps for conflicting legacy behavior.
- **Status** reports progress, stale evidence and blockers without edits.
- **Next** checks milestone 000 against its recorded full verification, revision and any later regressions. If 000 is unresolved, report it as the prerequisite and stop. Otherwise return the first unfinished, unblocked milestone in roadmap order whose prerequisites have verified completion. Report a missing roadmap, unresolved baseline or blocked dependency explicitly. Leave implementation to `feature`.
- **Review** checks for cycles, missing prerequisites, duplicated work, uncovered requirements and milestones that leave any supported component unusable. Return findings without edits.

For each entry include ID, scope, spec links, dependencies, acceptance examples, compatibility impact, status and evidence. Keep independent work ordered deterministically. Require the root Definition of Done for completion. Never infer completion from grammar support alone.
