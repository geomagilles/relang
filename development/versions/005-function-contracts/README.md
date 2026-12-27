# 005 — Typed functions and ordered defaults

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76`

[§5.1](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#51-named-functions) · [§10.1](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#101-statement-and-brace-boundaries) · [Grammar](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/ReLangV01.g4)

**Requires** 004

**Inventory** [CALL, BIND, SAVE](../../LANGUAGE.md)

## Acceptance

- `fn f(a: Int, b: Int = a): Int = b` returns 2 for `f(a: 2)`. Evaluate supplied arguments in textual order before omitted defaults in declaration order.
- Reject duplicate, missing, unknown or misplaced arguments, user overloads and ambiguous built-ins. An exact built-in wins over numeric widening.
- `fn f(a: Int = 1, b: Int): Int = a + b` accepts `f(b: 2)` and yields 3. Reject `f()` for missing b. Reject `fn f(): Int { true }` at the implicit return.
- Reject an unknown annotation at its declaration. Keep `fn f(): Int { let n = 7 }` consistent with the then-current 000 block value until 007 changes it to unit. Audit fixtures that rely on a false Unit annotation and migrate them before enabling the check.

## Compatibility and limits

Untyped parameters already fail with RL2005. Preserve this check. Replace RL2020 for a required parameter after a default with per-parameter binding. Correct mismatched implicit results before enforcing block annotations. In 007 recheck block typing as final statements change to unit.
