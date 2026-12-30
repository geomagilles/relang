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
Check the pin for drift and consult accepted decisions. Use `$feature-plan` for
missing scope or cases. In `development/versions/NNN-slug/`, follow `README.md`,
maintain `plan.md` and append dated results to `verification.md`. On resume,
compare the diff and prior evidence with the plan. Start at the first uncovered case.
Keep roadmap and dashboard synchronized.

## Implement and test each case

1. Use `$test` and `$conformance` for focused JUnit and shared cases. Confirm the
   intended test ran and reproduced the expected gap. If it passes, verify it
   exercises the relevant path before changing code.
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

## Synchronize documentation and hand off

Use [`$docs`](../docs/SKILL.md#feature-synchronization) for every increment.
Run examples against the implementation. Reuse matching read-only `$compliance` findings
to update `development/LANGUAGE.md` and both `development/COMPLIANCE.md` tables.
Under `$deliver`, let the coordinator run the integrated audit and finalize those records.

- **Standalone** — Run `$verify full` on the integrated candidate. Use `$native`
  on request or to qualify native behavior. Apply the full Definition of Done.
- **Under `$deliver`** — Return the integrated diff and focused evidence for
  independent review. Leave full verification, [native timing](../deliver/SKILL.md#verify-the-final-candidate)
  and publication to the coordinator. Carry deferred native cases forward.

Report changed behavior, example usage, checks and gaps. Only the workflow that
verifies completion updates the changelog, roadmap and dashboard together.
