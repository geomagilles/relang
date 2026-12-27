# 052 — Correct one registered success

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a`

[§5.2](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#52-inline-lambdas) · [§6.9](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#69-explicit-compensation) · [§9.1](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§10.3](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#103-compiler-and-editor-diagnostics) · [Failure §4.9](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-failures-proposal.md#49-compensation-failures) · [§3.6](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#36-panic)

**Requires** 042, 045

**Inventory** [WORK, HANDLE, FAIL, SAVE](../../LANGUAGE.md)

## Acceptance

- `booking.compensateWith { undo(it.id) }` keeps its identity and source type. For a successful correction, `compensate()` yields unit and `compensate(f)` keeps the exact f.
- Reject mutable captures, suspension and nonlocal returns, including through helpers. Skip failed targets. A second call reuses the recorded correction or error.
- If refund fails, `compensate(f)` yields a new CompensationFailed with original f, one forward ID and the failed correction as cause. Repeat through an alias after restart. Each call has a fresh aggregate and source ID, while the refund and its failure keep their IDs.
- Call `b.compensate()` immediately after registering an unsent booking. Withdraw it, record effective cancellation and send neither booking nor refund. For an already dispatched target, request cancellation and wait for evidence. A late success triggers exactly one refund. An effective cancellation requires none.

## Compatibility and limits

Reject a provable duplicate registration. Otherwise panic before changing the association. Warn at a failure exit if an uncompensated effect may remain and point to its registration. No automatic undo.
