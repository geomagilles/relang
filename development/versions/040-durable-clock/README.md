# 040 — UTC reads and absolute timers

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `3195b864788809ef6384afd13fcf26a0c424f2ac`

[§6.5](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#65-timers-and-deadlines) · [§8.1](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#81-natural-clock) · [§9.2](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation)

**Requires** 035

**Inventory** [WORK, HANDLE, SAVE](../../LANGUAGE.md)

## Acceptance

- At epoch plus 1ms, `timer(9223372036854775807ms)` panics without a handle or command. Reducing the delay by 1ms reaches the maximum timestamp.
- A relative timer outside the timestamp range panics before handle allocation or enqueue. A representable past deadline remains eligible after commit.
- `timer(1m)` records one absolute UTC deadline. `timer(timestamp)` fires no earlier than that instant. A restored previous `now()` value stays fixed while a new read can advance.
- Overdue timers are eligible after commit. A duplicate firing cannot replace the original timestamp. A ready read does not arm a queued timer.

## Compatibility and limits

Preserve duration units. Replay the migrated timer tests from 011. Distinct firings at equal UTC readings retain their queue order. No separate timeout primitive. Test timer races with signals in 041.
