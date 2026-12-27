---
name: feature
description: Implement one complete ReLang language increment by name, roadmap ID or next, including tests, documentation and tooling.
---

# Deliver a feature

Resolve the request using the existing plan or `feature-plan`. For `next`, follow `roadmap` selection rules and implement only the selected entry. An unresolved baseline or missing prerequisite blocks automatic selection. For a named feature use the requested scope. Do not silently add unrelated milestones.

1. Confirm semantics from the applicable spec and decisions. Capture current behavior and add missing `conformance` cases and focused JUnit tests with `test`. Reproduce actual gaps first. Preserve passing behavior and avoid unnecessary implementation changes.
2. Implement core semantics through the grammar, parser, type checker, bytecode lowering, compiler and runtime. Exercise error recovery and source ranges. Run focused tests after each change.
3. Follow `durability`, `native` and `runner` for affected state and host behavior. Verify unchanged consumers against the new cases too.
4. Follow `tooling` and the feature synchronization mode of `docs`. Keep examples executable with the delivered revision.
5. Apply the inventory and matrix rules in the root Definition of Done using `compliance` evidence. Run `verify full`, fix regressions within scope and rerun. Record the outcome and evidence against the roadmap entry when present.

Use the root Definition of Done even for features introduced without a roadmap. Report changed behavior, example usage, verification and outstanding gaps. Keep completion open when required evidence is missing.
