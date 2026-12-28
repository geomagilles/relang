---
name: baseline
description: Establish or repair end-to-end functional consistency for the current ReLang language. Use when implementation and repository-wide remediation are requested.
---

# Establish the functional baseline

Run only on explicit request. Follow AGENTS.md, including the specification fingerprint check.
Keep all of `specs/` strictly read-only, including contracts and conformance records. Use only
`development/` for implementation tracking. Never use a specification plan as a progress tracker.

Read `development/README.md`, `development/ROADMAP.md` and `development/versions/000-baseline/`.
Record the target commit in the increment README and identify local drafts separately. Preserve prior
runs. Capture the initial read-only compliance audit and full verification before implementation repairs.
Set 000 In progress in the roadmap and dashboard. Maintain its `plan.md` checklist and blockers.
Store run evidence in `verification.md`. Populate `development/LANGUAGE.md` and both tables in
`development/COMPLIANCE.md`. Reference external requirement IDs without editing the sources.

- Freeze the scope around supported behavior and intended but partial or broken current constructs. Document disagreements with the target spec. Escalate consequential design choices while proceeding with independent repairs.
- Turn each discrepancy into a reproducible case using `conformance`. Fix shared semantics in core first and check `durability`. Preserve working syntax and existing test expectations unless evidence establishes a defect.
- Address missing host capabilities through `native` and `runner`. Implement the smallest usable embedding interface and reference runner for current effects. Keep future distributed execution outside this milestone.
- Apply `tooling` and `docs` to current behavior. Verify packaged artifacts, runnable examples and a real documentation build.
- Wire reproducible fast and full checks into the build and CI where missing. Include npm and actual host tests. Make missing required suites visible and fail full verification when they cannot run. Document prerequisites and commands for a clean checkout.

Rerun affected checks after each repair, then run `verify full`. Refresh the inventory and matrices,
append the tested revision and results, and compare the specification fingerprint. Report blockers
and keep 000 open while any applicable criterion is unmet. On full success follow the root Definition
of Done to update the changelog, roadmap and dashboard. Stop at 000.
