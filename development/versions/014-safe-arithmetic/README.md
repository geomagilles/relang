# 014 — Parse integers and guard individual operators

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76`

[§4.1](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#41-values-and-literals) · [§10.2](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#102-strings-and-expressions) · [Grammar](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/ReLangV01.g4)

**Requires** 013

**Inventory** [NUM, OPS, TYPES, SAVE](../../LANGUAGE.md)

## Acceptance

- `Int.parse("42") +? 1` yields 43. Invalid and out-of-range strings yield `none`. Cover binary `+? -? *? /? %?` and unary `-?`.
- `1 /? 0` yields `none`. Evaluate a suspended right operand even if the left is absent. A strict failing subexpression still panics.

## Compatibility and limits

Additive. Keep strict operators strict and reject general postfix question marks. Do not mask failures inside operands.
