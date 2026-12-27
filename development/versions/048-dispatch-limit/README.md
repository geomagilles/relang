# 048 — Limit a batch of actions

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76`

[§6.10](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#610-limiting-action-dispatch) · [§9.1](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§10.3](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#103-compiler-and-editor-diagnostics) · [§11](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#11-short-canonical-example)

**Requires** 039, 041, 042, 045

**Inventory** [LIST, WORK, HOST, DIAG](../../LANGUAGE.md)

## Acceptance

- In fetchBatch, `urls.map { http.get(it) }.concurrency(3)` creates all handles before dispatch. Admit at most three distinct actions, restore positions on await and return [] on empty input.
- A nonpositive limit panics even on an empty or committed list. Discarding the returned list keeps the cap. A synchronous wait does not freeze it.
- An admitted A settles while C has an uncertain outcome. A releases its slot and makes the caller ready to withdraw B. Keep B queued until reconciliation lets the caller run. Restart before and after that withdrawal. If the wait stays unsatisfied, refill eligible slots normally.
- Pass a mixed group containing a spawned function, timer, receive and action. Only the action occupies a slot. Check a helper that commits during map and prove only still-uncommitted members acquire this limit.

## Compatibility and limits

Preserve aliases and source visibility. Exclude timers, receives and children. Until 049 reject unsupported overlapping configurations explicitly, never run them uncapped.
