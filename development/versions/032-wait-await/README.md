# 032 — Separate direct selection from collection

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76`

[§6.1](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#61-effect-boundary) · [§6.2](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#62-wait-await-and-propagation) · [§10.2](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#102-strings-and-expressions) · [Grammar](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/ReLangV01.g4)

**Requires** 029, 031

**Inventory** [HANDLE, FAIL, TYPES, SAVE](../../LANGUAGE.md)

## Acceptance

- `wait h` returns the original primitive on success even for absent data. `await h` and `await (wait h)` yield the same outcome, preserving failures.
- Reject wait on hidden S and member spellings of wait or await. Permit await on hidden S. Distinguish `!*T`, `*!T`, `*T?` and `*(T?)`.

## Compatibility and limits

Keep handle-containing business data intact. Introduce direct sources for each composite in its own slice and test both APIs on it.
