# 032 — Separate direct selection from collection

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8`

[§6.1](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#61-effect-boundary) · [§6.2](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#62-wait-await-and-propagation) · [§10.2](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#102-strings-and-expressions) · [Grammar](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/ReLangV01.g4)

**Requires** 029, 031

**Inventory** [HANDLE, FAIL, TYPES, SAVE](../../LANGUAGE.md)

## Acceptance

- `wait h` returns the original primitive on success even for absent data. `await h` and `await (wait h)` yield the same outcome, preserving failures.
- Reject wait on hidden S and member spellings of wait or await. Permit await on hidden S. Distinguish `!*T`, `*!T`, `*T?` and `*(T?)`.

## Compatibility and limits

Keep handle-containing business data intact. Introduce direct sources for each composite in its own slice and test both APIs on it.
