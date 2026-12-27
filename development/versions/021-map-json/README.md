# 021 — Immutable maps and JSON object literals

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76`

[§4.3](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#43-collections) · [§10.1](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#101-statement-and-brace-boundaries) · [§10.2](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#102-strings-and-expressions) · [Grammar](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/ReLangV01.g4)

**Requires** 018, 019

**Inventory** [DATA, LIST, VAL](../../LANGUAGE.md)

## Acceptance

- `let m: Map<Int, Int> = { 1: 2 }` gives 3 for `m.put(1, 3)[1]` while `m[1]` remains 2. A string-key object without map context is Json.
- Reject duplicate decoded keys such as 1 and 01, dynamic or interpolated keys, and untyped integer-key objects. Missing and stored none both read as none.
- In a match arm, `{}` is unit, `({})` forces an object, and `{ "a": 1 }` is unambiguously an object. Accept the latter without parentheses.
- `m?.put(k, effect())` skips the argument on absence. With a present map, resume inside the argument without evaluating the receiver twice. Reject `"$x"` as a key and accept `"\$x"`.

## Compatibility and limits

Keep the existing Json conversion path during migration. Do not infer a map from brace syntax alone.
