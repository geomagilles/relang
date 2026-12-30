---
name: feature
description: Implement one ReLang increment by ID, name or next, including tests, documentation and tooling. Use deliver for publication and PR review.
---

# Implement one increment

## Establish the starting point

Read the [dashboard](../../../development/README.md) and [roadmap](../../../development/ROADMAP.md#selection-rules).
Confirm verified completion of 000 and all dependencies. Report missing prerequisites
without starting 000. For a standalone named request absent from the roadmap,
use `$roadmap` to assign only that entry. Under `$deliver`, retain its selected ID.

Follow [specification protections](../../../AGENTS.md#specification-protection).
Check the pin for drift and consult accepted decisions. Confirm
[implementation readiness](../feature-plan/SKILL.md#implementation-readiness)
before editing code. Reuse the coordinator's current assessment or invoke
`$feature-plan` to fill gaps. In `development/versions/NNN-slug/`, follow `README.md`.
On resume, compare the diff and prior evidence with the plan. Start at the first uncovered case.
For standalone work, maintain `plan.md`, append dated results to `verification.md`
and keep roadmap and dashboard synchronized. During delivery, send those updates
to the coordinator. Respect [native eligibility](../deliver/SKILL.md#native-qualification)
when selecting cases to execute.

## Implement and test each case

1. Use `$test` and `$conformance` for focused JUnit and shared cases. Confirm the
   intended test ran and reproduced the expected gap. If it passes, verify it
   exercises the relevant path and retain that evidence. For confirmed defects,
   add a regression. Include valid, invalid and boundary cases. For example,
   [025](../../../development/versions/025-transfer-boundary/README.md) rejects
   even an empty handle list before dispatch. A populated list alone could
   miss a check that only inspects values.
2. Follow the nearest construct through grammar, parsing, name resolution, typing,
   bytecode lowering and emission, execution and diagnostics. Change affected layers
   and check unchanged consumers. Update current callers and fixtures under the
   pre-release rule. Run focused tests after each change, including negative cases,
   error recovery, source ranges and regressions.
3. Use `$durability` and `$runner` to compare uninterrupted execution with
   fresh-process restoration. Check partially evaluated operands, effect counts
   and one event per transition. Follow the [RFC process](../../../development/decisions/README.md)
   before changing persisted formats, runtime tags or compatibility contracts.
4. Check language intelligence and packaged editors with `$tooling`. Record which
   consumers exercised each case and any missing evidence.

## Hand off evidence

Report behavior, affected consumers, example usage, focused results and gaps.

- **Under `$deliver`** — Return the integrated diff, documentation inputs and
  deferred cases to the coordinator. It owns shared records, the
  [documentation step](../deliver/SKILL.md#update-documentation-for-every-increment),
  compliance audit, candidate verification and publication.
- **Standalone** — Invoke [`$docs`](../docs/SKILL.md#feature-synchronization),
  run `$verify full` and use `$native` on request or to qualify native behavior.
  Submit the evidence to `$compliance`. Close gaps and update `development/LANGUAGE.md`
  and both `development/COMPLIANCE.md` tables. Apply the full Definition of Done.

Only the workflow that verifies completion updates the changelog, roadmap and
dashboard together.
