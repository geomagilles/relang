# 006 — Immutable let and mutable var

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8`

[§5.1](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#51-named-functions) · [§10.1](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#101-statement-and-brace-boundaries) · [Grammar](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/ReLangV01.g4) · [§10.3](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#103-compiler-and-editor-diagnostics)

**Requires** 005

**Inventory** [BIND, FLOW, EDIT](../../LANGUAGE.md)

## Acceptance

- `var x = 1` followed by `x = x + 1` yields 2 on read. A shadowing binding does not update the outer slot.
- Reject writes to `let`, parameters and iteration bindings. Warn for a never-reassigned `var`. Verify captured writes as traversal support expands.

## Scope and limits

Both forms use the existing local slots. A write resolves the nearest declaration.
An assignment to a parameter reports `RL2012`. A write to a loop variable or
a `let` reports `RL2026` at the target. An unwritten `var` reports `RL2027`
at the declaration. Assignments from immediate predicates count as writes.
The current traversal forms are `any`, `all` and `find`. General lambda support
is outside this increment.

The [slot case](../../../conformance/durability/mutable-slots/program.re)
returns 12 after two checkpoints with no external commands. The
[conditional case](../../../conformance/control/mutable-conditional/program.re)
returns 2 without a warning. A mutable Float still rejects an Int assignment
with `RL2001` unless the expression explicitly converts the value.
