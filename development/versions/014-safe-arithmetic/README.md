# 014 — Parse integers and guard individual operators

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a`

[§4.1](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#41-values-and-literals) · [§10.2](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#102-strings-and-expressions) · [Grammar](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/ReLangV01.g4)

[ADR 10.2](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/design-decisions.md#adr-102--require-explicit-numeric-conversions)

**Requires** 013

**Inventory** [NUM, OPS, TYPES, SAVE](../../LANGUAGE.md)

## Acceptance

- `Int.parse("42") +? 1` yields 43. Invalid and out-of-range strings yield `none`. Cover binary `+? -? *? /? %?` and unary `-?`.
- `1 /? 0` yields `none`. Evaluate a suspended right operand even if the left is absent. A strict failing subexpression still panics.
- Reject `1 +? 2.0`, mixed optional types even when absent, and Float remainder. A static mismatch never produces `none`. Test both operand orders for each operator. Use one underlying numeric type throughout.

## Compatibility and limits

Additive. Keep strict operators strict and reject general postfix question marks. Do not mask failures inside operands.
