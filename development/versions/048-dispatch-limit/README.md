# 048 — Limit a batch of actions

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76`

[§6.10](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#610-limiting-action-dispatch) · [§9.1](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§10.3](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#103-compiler-and-editor-diagnostics) · [§11](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#11-short-canonical-example)

**Requires** 039, 045

**Inventory** [LIST, WORK, HOST, DIAG](../../LANGUAGE.md)

## Acceptance

- In fetchBatch, `urls.map { http.get(it) }.concurrency(3)` creates all handles before dispatch. Admit at most three distinct actions, restore positions on await and return [] on empty input.
- A nonpositive limit panics even on an empty or committed list. Discarding the returned list keeps the cap. A synchronous wait does not freeze it.

## Compatibility and limits

Preserve aliases and source visibility. Exclude timers, receives and children. Until 049 reject unsupported overlapping configurations explicitly, never run them uncapped.
