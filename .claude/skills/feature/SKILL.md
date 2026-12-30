---
name: feature
description: Implement one complete ReLang language increment by name, roadmap ID or next, including tests, documentation and tooling.
---

# Deliver a feature

Read `development/README.md` and `development/ROADMAP.md`. Both named and automatic implementation
require verified completion of 000. If missing, report the prerequisite without starting 000.
For `next`, follow roadmap selection rules. For a named implementation request missing from the
roadmap, use `roadmap` to assign a stable ID and add only that entry first. Check dependencies,
then use `feature-plan` to fill a missing plan before implementation. Keep `specs/` strictly read-only and follow the
fingerprint checks in AGENTS.md. Check the pinned specification for drift before implementing.
For the selected `development/versions/NNN-slug/`, follow `README.md`, maintain `plan.md` and
append evidence to `verification.md`. Keep roadmap and dashboard synchronized during work.

1. Confirm semantics from the applicable spec and decisions. Apply the pre-release rule in AGENTS.md. Update current callers and fixtures with the implementation. Add missing `conformance` cases and focused JUnit tests with `test`. Reproduce actual gaps first. Preserve unaffected behavior and avoid unnecessary implementation changes.
2. Implement core semantics through the grammar, parser, type checker, bytecode lowering, compiler and runtime. Exercise error recovery and source ranges. Run focused tests after each change.
3. Follow `durability` and `runner` for affected JVM state and host behavior. Use `native` on request or to qualify native behavior. For standalone work, run applicable native checks on the integrated candidate and record any missing evidence. When called by `deliver`, follow the [merge candidate rules](../deliver/SKILL.md#verify-the-final-candidate) for timing. Record which consumers exercised the new cases.
4. Follow `tooling` and the feature synchronization mode of `docs`. Keep examples executable with the delivered revision. Apply the [Language Guide criteria](../../../relang-docs/AGENTS.md#language-guide) even for older plans. Close gaps in the affected chapters and record the rule-to-section links.
5. Apply the inventory and matrix rules in the root Definition of Done using `compliance` evidence. For standalone feature work, run `verify full` on the integrated candidate and record outcomes and blockers. When called by `deliver`, hand over the integrated candidate and its focused evidence for independent review, PR feedback and final verification. The workflow that verifies completion updates `development/CHANGELOG.md`, the roadmap and the dashboard together.

For persisted state or compatibility changes, follow [the snapshot RFC workflow](../../../development/decisions/README.md).
Report changed behavior, example usage, verification and outstanding gaps. Keep completion open when required evidence is missing.
