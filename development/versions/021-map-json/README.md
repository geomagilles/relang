# 021 — Immutable maps and JSON object literals

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `3195b864788809ef6384afd13fcf26a0c424f2ac`

[§4.3](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#43-collections) · [§10.1](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#101-statement-and-brace-boundaries) · [§10.2](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#102-strings-and-expressions) · [Grammar](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/ReLangV01.g4)

[§5.1 Evaluation order](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#51-named-functions) · [Lookup and update](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-collections-proposal.md#92-lookup-and-update) · [ADR 3c.2.6](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/design-decisions.md#adr-3c26--compose-optional-navigation-steps)

**Requires** 013, 018, 019, 020

[020](../020-list-access/README.md) supplies the `?[` token and receiver check. Extend that access path to typed maps.

**Inventory** [DATA, LIST, VAL](../../LANGUAGE.md)

## Acceptance

- Insert exact integers and shortest round-tripping finite Float decimals into JSON. Normalize signed zeros. Infinity and NaN panic at insertion.
- `let m: Map<Int, Int> = { 1: 2 }` gives 3 for `m.put(1, 3)[1]` while `m[1]` remains 2. A string-key object without map context is Json.
- Reject duplicate decoded keys such as `1` and `01`, computed or interpolated keys in literals and untyped integer-key objects. Lookup and `put` accept computed keys.
- In a match arm, `{}` is unit, `({})` forces an object, and `{ "a": 1 }` is unambiguously an object. Accept the latter without parentheses.
- `m?.put(k, effect())` skips the argument on absence. With a present map, resume inside the argument without evaluating the receiver twice. Reject `"$x"` as a key and accept `"\$x"`.

### Optional map lookup

For `Map<K, V>`, `m[k]` requires a present map and a key of type `K`. The form `m?[k]` also accepts `Map<K, V>?` and `K?` independently or together. Both forms return `V?`, with one `none` alternative even when `V` is optional.

```relang
let counts: Map<String, Int?> = { "pending": 2, "unknown": none }
let key: String? = none
let missingMap: Map<String, Int>? = none
let value: Int? = counts?["pending"]  // 2
let absent = counts?[key]             // none
let missing = counts?["done"]         // none
let stored = counts?["unknown"]       // none
let fallback = missingMap?["done"] ?? 0  // 0
```

- Repeat with `Int` keys. Check that `counts["done"]` and `counts["unknown"]` also yield `none`. For record values, chain `users?[id]?.name`.
- Evaluate the receiver of `m?[readKey()]` once. An absent map skips the call, including any panic, command or suspension. A present map, even an empty one, evaluates the key once. A panic in that call still terminates execution.
- Type-check skipped keys. Reject `missingMap?[1]` at `1`, `counts[key]` at the optional key and `missingMap["done"]` at the optional receiver. Reject map slicing and the former list suffix spelling `counts["done"]?`.

## Compatibility and limits

021 introduces both strict `m[k]` and optional `m?[k]` lookup. In `m[k]?.field`, the lookup stays strict and only member access is optional. Optional access can skip key effects. Bind the receiver and then the key before lookup when both must run. Persisting maps extends the snapshot format (§3.4). Require a reviewed [snapshot RFC](../../decisions/README.md#snapshot-and-runtime-compatibility-rfcs) for JSON and Protobuf, with distinct integer and string keys, deterministic encoding and explicit refusal by unsupported readers. Keep exact-build resume checks.

Keep the existing Json conversion path during migration. Do not infer a map from brace syntax alone.
