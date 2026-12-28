---
name: roadmap
description: Build or review a dependency-ordered ReLang implementation roadmap from the v0.1 specification. Also handles status and next-feature queries.
---

# Sequence complete language increments

Read `specs/README.md`, `specs/v0.1/README.md`, the canonical specification and applicable decisions. Treat `specs/hors-v0.1/` as background. Compare each requirement with the current inventory, compliance matrix and tests. Flag unknowns when evidence is missing.

Treat all of `specs/` as strictly read-only. Its phases, governance requirements and tickets
are reference material only. Preserve useful cross-references without inheriting their status or order.
Use `development/ROADMAP.md` as the sole implementation tracker. Consult `development/README.md`,
`development/LANGUAGE.md` and `development/COMPLIANCE.md`. Never start baseline implicitly.

- **Generate or update** only on request. A named `feature` implementation request after verified 000
  authorizes adding that missing entry with the next unused ID before planning. An analysis or
  `feature-plan` request alone does not. Follow the root specification protection rules. Preserve 000,
  stable IDs and completed history. Pin the target specification commit for the planning pass. Label
  assumptions when 000 is pending. Reconcile the target coverage table, dependencies and dashboard.
  Split complex changes into independently usable increments. Apply the pre-release rule in AGENTS.md. Include updates to current examples and fixtures.
  Use `spec-diff` for changed requirements. Keep detailed checklists in the increment directories.
- **Status** uses the read-only `dev-status` skill.
- **Next** applies the selection rules in `development/ROADMAP.md`. Verify claimed completion against
  each prerequisite's `verification.md`. Return the selected ID or a concrete blocker without edits.
- **Review** checks for cycles, missing prerequisites, duplicated work, uncovered requirements and milestones that leave any supported component unusable. Return findings without edits.

For each entry include ID, scope, spec links, dependencies and status. Link acceptance examples, affected consumers and evidence when available. Keep independent work ordered deterministically. Require the root Definition of Done for completion. Never infer completion from grammar support alone.
