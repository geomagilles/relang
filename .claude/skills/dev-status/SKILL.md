---
name: dev-status
description: Summarize current ReLang development progress, blockers, verified behavior and the next eligible increment. Read-only, without running verification.
---

# Report development status

Read the root AGENTS.md and `development/README.md`. Scope an optional numeric ID or feature name
to its row in `development/ROADMAP.md`. Otherwise summarize the whole project. Report missing records
or ambiguous names without creating files. Do not start baseline, tests, planning or implementation.

- Check roadmap status and dependencies against the increment's `README.md`, `plan.md` and
  `verification.md` in `development/versions/`. Use the selection rules in the roadmap.
  Treat an unverified 000 as a prerequisite, never as an instruction to run it.
- Identify the last completed increment, active work, blockers, next eligible entry and the last
  fully verified implementation revision. Compare with the current checkout and flag unverified
  changes. Distinguish stale evidence from a demonstrated regression.
- Check `development/CHANGELOG.md` for delivered entries, `development/LANGUAGE.md` for supported
  constructs and `development/COMPLIANCE.md` for component evidence and target coverage. State unknown
  values explicitly. Give a coverage ratio only for a defined denominator and matching target revision.
- Flag conflicts between dashboard, roadmap and evidence with file links. Report the specification
  pin and any known drift. Keep `specs/` read-only. Never infer progress from contracts or conformance records.

Return a short summary with links to the relevant plan, evidence and next action. When 000 has
not started, say that current functionality is unassessed. Do not report zero support.
