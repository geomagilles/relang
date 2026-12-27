# 040 — UTC reads and absolute timers

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76`

[§6.5](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#65-timers-and-deadlines) · [§8.1](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#81-natural-clock) · [§9.2](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation)

**Requires** 032, 033

**Inventory** [WORK, HANDLE, SAVE](../../LANGUAGE.md)

## Acceptance

- `timer(1m)` records one absolute UTC deadline. `timer(timestamp)` fires no earlier than that instant. A restored previous `now()` value stays fixed while a new read can advance.
- Overdue timers are eligible after commit. A duplicate firing cannot replace the original timestamp. A ready read does not arm a queued timer.

## Compatibility and limits

Preserve duration units and legacy timer tests. No separate timeout primitive. Test timer races with signals in 041.
