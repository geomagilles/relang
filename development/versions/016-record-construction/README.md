# 016 — Constructor calls and field defaults

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5`

[§4.5](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-spec-v0.1-canonique.md#45-named-data) · [§5.1](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-spec-v0.1-canonique.md#51-named-functions) · [§10.1](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-spec-v0.1-canonique.md#101-statement-and-brace-boundaries) · [Grammar](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/ReLangV01.g4)

[ADR 12.1](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/design-decisions.md#adr-121--use-positional-and-named-arguments-for-construction)

**Requires** 009, 015

**Inventory** [DATA, BIND, SAVE](../../LANGUAGE.md)

## Acceptance

- `type P { x: Int, y: Int = 2, z: Int? }` gives fields 1, 2 and none for `P(1)`. Check `P(1, y: 3)`, `P(y: 3, x: 1)` and `Marker()`. A field default wins over optional absence. Require the same syntax for user variants and signal payloads.
- Reject missing required, duplicate or unknown fields and a same-shaped unrelated record. Reject positional arguments after labels, a second binding by name and implicit numeric conversion. Reject a call to a group. Resolve imported constructors through 009, including alias and visibility conflicts.
- With a list of P values, `for P { x } in points { … }` extracts x by field name on every iteration. Reject an unknown or duplicate field before running the loop.
- `P(1, 2)` warns once. `P(1)` and `P(x: 1, y: 2)` stay silent. Apply the 005 labels and alias rules. A call to a function and a constructor with a conflicting binding must fail resolution.
- Reject `P { x: 1 }` in the parser. Parse `P { x }` as a trailing lambda and reject it for a constructor. Keep `let P { x } = p` as a statement. Test a valid constructor call in interpolation. Compare a supported built-in lambda with the same expression outside the string.

## Compatibility and limits

Keep field names on the wire and require explicit projection even for single-field domain types. Migrate `Pair { a: 40, b: 2 }` to `Pair(a: 40, b: 2)`. Convert any draft shorthand by name. Preserve declarations, local and loop bindings, blocks, objects and lambdas. Compare archived builds separately.
