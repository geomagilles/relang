# 005 — Typed functions and ordered defaults

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76`

[§5.1](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#51-named-functions) · [§10.1](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#101-statement-and-brace-boundaries) · [Grammar](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/ReLangV01.g4)

**Requires** 004

**Inventory** [CALL, BIND, SAVE](../../LANGUAGE.md)

## Acceptance

- `fn f(a: Int, b: Int = a): Int = b` returns 2 for `f(a: 2)`. Evaluate supplied arguments in textual order before omitted defaults in declaration order.
- Reject duplicate, missing, unknown or misplaced arguments, user overloads and ambiguous built-ins. An exact built-in wins over numeric widening.

## Compatibility and limits

Require types on parameters at the source cutover. Give inferred legacy parameters explicit annotations first. Keep expression and block functions usable.
