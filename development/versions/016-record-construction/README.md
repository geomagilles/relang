# 016 — Nominal records and field defaults

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76`

[§4.5](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#45-named-data) · [§5.1](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#51-named-functions) · [§10.1](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#101-statement-and-brace-boundaries) · [Grammar](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/ReLangV01.g4)

**Requires** 015

**Inventory** [DATA, BIND, SAVE](../../LANGUAGE.md)

## Acceptance

- `type P { x: Int, y: Int = 2, z: Int? }` with local `x = 1` gives fields 1, 2 and none for `P { x }`. Extract named fields in bindings.
- Reject missing required, duplicate or unknown fields and a same-shaped unrelated record. Resolve the one-name brace by lookup, never by desired result type.
- With a list of P values, `for P { x } in points { … }` extracts x by field name on every iteration. Reject an unknown or duplicate field before running the loop.

## Compatibility and limits

Keep field names on the wire and require explicit projection even for single-field domain types. Constructor calls and record match patterns remain proposals.
