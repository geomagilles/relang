# 015 — Aliases, unions and ordered products

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a`

[§4.2](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#42-optionals) · [§4.4](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#44-products-and-unions) · [§4.5](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#45-named-data) · [§10.2](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#102-strings-and-expressions) · [Grammar](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/ReLangV01.g4)

**Requires** 007

**Inventory** [TYPES, BIND, MATCH](../../LANGUAGE.md)

## Acceptance

- `type Pair = Int & Int` admits `(2 & 2)`. Destructure nested products in a binding or loop. Normalize repeated optionals and duplicate union members.
- Reject recursive aliases and mismatched binding shapes. Retain product order, left grouping, duplicate positions and separate Int and Float alternatives.
- Reject `none` in an Int binding, argument, field, assignment or return. Preserve it for `Int?`. Reject `let x: Int = none` before the downstream operation can fail at runtime.
- Destructure `for (a & b) in [(1 & 2)] { … }`. Preserve the difference between `(1 & (2 & 3))` and `((1 & 2) & 3)` after resume.

## Compatibility and limits

000 flattens nested products. Preserve the absence restrictions introduced in 002. Rebuild flat fixtures explicitly with the intended left grouping. Recheck optional sentinels and match arms after normalization. Expand fallible and handle forms when introduced. Review persisted product layout under the RFC policy.
