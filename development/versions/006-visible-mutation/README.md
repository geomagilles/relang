# 006 — Immutable let and mutable var

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76`

[§5.1](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#51-named-functions) · [§10.1](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#101-statement-and-brace-boundaries) · [Grammar](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/ReLangV01.g4) · [§10.3](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#103-compiler-and-editor-diagnostics)

**Requires** 004

**Inventory** [BIND, FLOW, EDIT](../../LANGUAGE.md)

## Acceptance

- `var x = 1` followed by `x = x + 1` yields 2 on read. A shadowing binding does not update the outer slot.
- Reject writes to `let`, parameters and iteration bindings. Warn for a never-reassigned `var`. Verify captured writes as traversal support expands.

## Compatibility and limits

Migrate reassigned locals to `var` before making `let` immutable. Preserve single-assignment programs and archived source for old executions.
