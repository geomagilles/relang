# 000 — Functional baseline

[Roadmap and status](../../ROADMAP.md) · [Work plan](plan.md) · [Evidence](verification.md)

| Field | Value |
| --- | --- |
| Target | [v0.1](../../../specs/v0.1/README.md) |
| Specification revision | Unpinned until baseline work starts |
| Dependencies | None |
| Implementation revision | None verified |

## Objective

Establish which programs the current implementation supports and make those guarantees consistent
across execution modes, editor integrations and documentation. Identify discrepancies with the target
without introducing new target features or changing the specification.

## Acceptance

- Inventory current syntax, examples, results, errors and known limitations with reproducible cases.
- Verify suspension and restoration, command emission and one-event-at-a-time delivery where applicable.
- Demonstrate equivalent behavior across applicable hosts and usable editor integrations.
- Publish current documentation, [compliance evidence](../../COMPLIANCE.md) and reproducible verification.
- Satisfy the [Definition of Done](../../../AGENTS.md#definition-of-done). Record compatibility risks
  before changing any existing behavior or persisted format.

No audit or implementation work is implied by this record.
