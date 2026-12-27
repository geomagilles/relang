# 000 — Functional baseline

[Roadmap and status](../../ROADMAP.md) · [Work plan](plan.md) · [Evidence](verification.md)

| Field | Value |
| --- | --- |
| Target | [v0.1](../../../specs/v0.1/README.md) |
| Specification revision | `76edd3ec40d9667c4bae6f9b7b656559bdaf4f43` |
| Dependencies | None |
| Implementation revision | Started from `76edd3ec40d9667c4bae6f9b7b656559bdaf4f43`. See evidence for tested changes. |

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

No local specification drafts were present at the start. All specification files are read-only.

## Compatibility

- Existing valid source forms remain available. Direct signed minimum Int now parses, overflowing
  Int and Duration literals are rejected during checking, and interpolation of a large integral
  Float no longer saturates at a signed integer limit. Programs relying on prior wraparound of
  duration literals will fail with RL2021.
- No worker schema, step wire format or runtime tag changed. The worker embeds a build identity
  derived from core sources. Keep the matching binary and source for existing executions.
  The compiler preserves exact line endings, so retain the original executable for snapshots
  created with the earlier normalized source. No migration is attempted.
- Distribute the complete compiler installation or keep its sibling libraries as described in
  the [compiler instructions](../../../relang-compiler/README.md). Generated programs remain standalone.
- The [reference runner](../../../experiments/native-runtime/README.md) is a deterministic local
  host for echo and fail commands. Existing external publishers retain explicit acknowledgement.
  No production transport, external side-effect guarantee or distributed scheduler is implied.
