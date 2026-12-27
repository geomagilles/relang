# ReLang development status

| Question | Current answer |
| --- | --- |
| What is the target? | [ReLang v0.1](../specs/v0.1/README.md) |
| What has been delivered? | No increment has been verified under this process. |
| What is active? | None |
| What comes next? | [000 — Functional baseline](versions/000-baseline/README.md), **Not started** |
| Last full verification | [Not run](versions/000-baseline/verification.md) |
| Current functional compliance | Unknown pending the initial audit |
| Target coverage | Unmeasured |

The repository already contains an implementation. Empty records mean it has yet to be assessed here.
Start with the [baseline plan](versions/000-baseline/plan.md). Feature selection waits for verified completion of 000.

## Where to look

| Record | Purpose |
| --- | --- |
| [Roadmap](ROADMAP.md) | Increment order, dependencies, status and next selection |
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
