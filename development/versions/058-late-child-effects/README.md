# 058 — Reconcile effects after a child timeout

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a`

[§6.7](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#67-ownership-cancellation-and-observation) · [§6.9](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#69-explicit-compensation) · [§9.2](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation) · [§9.4](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#94-runtime-diagnostics)

**Requires** 053

**Inventory** [WORK, HOST, FAIL](../../LANGUAGE.md)

## Acceptance

- A timed-out child later completes an effect. Describe must retain the parent timeout and independent evidence of the child outcome.
- No late success handler can run on a permanently failed spawn. Test cancel-before-start and a duplicate late report after restart.

## Compatibility and limits

Blocked on responsibility for the child’s late effects. Do not reopen the parent or invent automatic rollback.
