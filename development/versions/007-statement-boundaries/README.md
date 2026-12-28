# 007 — Lines, blocks and loop control

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8`

[§10.1](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#101-statement-and-brace-boundaries) · [§10.2](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#102-strings-and-expressions) · [Grammar](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/ReLangV01.g4)

**Requires** 006

**Inventory** [SRC, FLOW, CALL](../../LANGUAGE.md)

## Acceptance

- A leading minus starts a fresh unary expression. A trailing minus continues subtraction. A bare return yields unit. Recreate loop bindings on each iteration.
- A call cannot attach across a newline. Test the same rule for indexing in 020. A leading dot continues a chain. Reject an orphan break or continue and a value context for an if without else.
- `fn f() { let x = 7 }` changes from 7 to unit. Check final assignment and a final if without else too. Reject the new result under an Int annotation. Preserve 7 by ending in `x`.
- Iterate a list once in source order. `for x in [1, 1] { … }` visits both positions with fresh immutable bindings. A typed empty list skips the body.

## Compatibility and limits

Detect changed grouping before migrating multiline source. Retain old separators until a function-only entry point exists.
