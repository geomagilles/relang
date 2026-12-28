# ReLang development status

| Question | Current answer |
| --- | --- |
| What is the target? | [ReLang v0.1](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/README.md) at `2f7998c`. See the [planning basis](ROADMAP.md#planning-basis). [020](versions/020-list-access/README.md) uses `f46a818` for optional list navigation. |
| What has been delivered? | Through [004 — Located diagnostics across hosts](versions/004-diagnostic-locations/README.md), **Done** |
| What is active? | No active increment |
| What comes next? | [005 — Typed functions and ordered defaults](versions/005-function-contracts/README.md) |
| How far does the plan go? | [60 increments after 000](ROADMAP.md#reading-the-sequence), through [060 — v0.1 readiness](versions/060-v01-readiness/README.md). |
| Which decisions are pending? | [056–058](ROADMAP.md#decisions-needed-for-full-compensation) need rules for overlapping registrations, winning selections and late child effects. They block full readiness. |
| Last full verification | [2026-12-28, local macOS arm64](versions/004-diagnostic-locations/verification.md) |
| Current functional compliance | [20 behavior families](COMPLIANCE.md). All required local suites passed. Direct evidence varies by host. |
| Target coverage | [Partial](COMPLIANCE.md#target-coverage). The register maps 73 validated decisions and 16 governance IDs. The audit assigns 67 decision cases and 55 recovery traces. Overall denominator unknown. |

[021](versions/021-map-json/README.md#optional-map-lookup) uses the same `f46a818` revision as [020](versions/020-list-access/README.md) and depends on its `?[` syntax for optional map lookup.

## Where to look

| Record | Purpose |
| --- | --- |
| [Roadmap](ROADMAP.md) | Increment order, dependencies, status and next selection |
| [Roadmap audit](audits/roadmap-v0.1/1a2bbc0/README.md) | Independent review, migration cases, workflow simulations and verification |
| [Language](LANGUAGE.md) | Current syntax, semantics and limitations |
| [Compliance](COMPLIANCE.md) | Evidence by execution mode and coverage of target requirements |
| [Changelog](CHANGELOG.md) | Delivered behavior grouped by increment and release |
| [Decisions](decisions/README.md) | Implementation choices, rationale and consequences |
| [User documentation](../relang-docs/README.md) | How to use the language |

## Keeping records consistent

The roadmap owns ordering and status. This page summarizes it. Each `versions/NNN-slug/` directory owns
the scope in `README.md`, the work checklist in `plan.md` and the evidence in `verification.md`.
Copy the structure of 000 for a new increment, replacing its content. Keep completed records historical.
Use stable increment IDs in all cross-references. Release tags are independent of these IDs.

Record the target version and full Git commit containing the specification used for each plan.
Keep this pin separate from the revision tested. Identify uncommitted inputs explicitly.
When the target evolves, use `$spec-diff` to assess impact. Record gaps here in development records
and schedule follow-up work without rewriting completed increments or modifying `specs/`.

Use `$dev-status` for a read-only summary. A stale dashboard, missing evidence or later regression
must be reported even if the roadmap says Done.
