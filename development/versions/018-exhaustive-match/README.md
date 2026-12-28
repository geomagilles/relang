# 018 — Exhaustive match and type tests

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8`

[§4.4](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#44-products-and-unions) · [§4.5](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#45-named-data) · [§10.1](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#101-statement-and-brace-boundaries) · [§10.2](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#102-strings-and-expressions) · [§10.3](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#103-compiler-and-editor-diagnostics) · [Grammar](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/ReLangV01.g4) · [§7.1](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#71-unique-type)

[ADR 11.2](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/design-decisions.md#adr-112--defer-record-destructuring-in-match-patterns)

**Requires** 017

**Inventory** [MATCH, FLOW, TYPES](../../LANGUAGE.md)

## Acceptance

- `match x { a: A -> a, is B -> x }` covers S. Test `is not`, ordered literal and product patterns, optional absence and nested typed bindings.
- Reject an uncovered variant and subjectless conditions without a final wildcard. An ambiguous `{}` arm parses as a block yielding unit. Add object controls in 021.
- For a named subject use `is Declined` and project its reason. For an expression use `d: Declined`, then `let Declined { reason } = d` in the arm body. Reject `Declined { reason }` as a pattern at top level and nested in a product.

## Compatibility and limits

Replace fallthrough RL3003 cases with explicit arms before enforcing static rejection. Record destructuring in patterns is deferred beyond v0.1. Preserve named bindings in the body and product patterns.
