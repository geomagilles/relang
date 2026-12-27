# 052 — Correct one registered success

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76`

[§5.2](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#52-inline-lambdas) · [§6.9](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#69-explicit-compensation) · [§9.1](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§10.3](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#103-compiler-and-editor-diagnostics) · [Failure §4.9](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-failures-proposal.md#49-compensation-failures) · [§3.6](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#36-panic)

**Requires** 038, 045

**Inventory** [WORK, HANDLE, FAIL, SAVE](../../LANGUAGE.md)

## Acceptance

- `booking.compensateWith { undo(it.id) }` keeps its identity and source type. Explicit `compensate()` yields unit on successful correction. `compensate(f)` keeps the exact f.
- Reject mutable captures, suspension and nonlocal returns, including through helpers. Skip failed targets. A second call reuses the recorded correction or error.

## Compatibility and limits

Reject a provable duplicate registration. Otherwise panic before changing the association. Warn at a failure exit if an uncompensated effect may remain and point to its registration. No automatic undo.
