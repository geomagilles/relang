# 029 — Make postfix bang unwrap an optional

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76`

[§4.2](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#42-optionals) · [§6.2](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#62-wait-await-and-propagation) · [§10.2](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#102-strings-and-expressions) · [Grammar](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/ReLangV01.g4)

**Requires** 028

**Inventory** [TYPES, OPS, FAIL](../../LANGUAGE.md)

## Acceptance

- A present optional unwraps to its value. `await task!` unwraps an optional handle first. `(await task catch return)!` unwraps optional successful data.
- Reject bang on a plain handle or nonoptional result. For none, record a panic even inside a fallback. Check successive member and unwrap suffixes in source order.

## Compatibility and limits

Breaking change. Require reviewed migration for ambiguous old expressions before switching semantics. Pin legacy runs to their original build.
