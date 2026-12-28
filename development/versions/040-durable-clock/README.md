# 040 — UTC reads and absolute timers

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8`

[§6.5](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#65-timers-and-deadlines) · [§8.1](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#81-natural-clock) · [§9.2](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation)

**Requires** 035

**Inventory** [WORK, HANDLE, SAVE](../../LANGUAGE.md)

## Acceptance

- `timer(1m)` records one absolute UTC deadline. `timer(timestamp)` fires no earlier than that instant. A restored previous `now()` value stays fixed while a new read can advance.
- Overdue timers are eligible after commit. A duplicate firing cannot replace the original timestamp. A ready read does not arm a queued timer.

## Compatibility and limits

Preserve duration units. Replay the migrated timer tests from 011. Distinct firings at equal UTC readings retain their queue order. No separate timeout primitive. Test timer races with signals in 041.
