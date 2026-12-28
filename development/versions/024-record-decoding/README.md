# 024 — Decode JSON into typed records

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `3195b864788809ef6384afd13fcf26a0c424f2ac`

[§4.7](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#47-equality-and-conversions)

**Requires** 021, 023

**Inventory** [VAL, DATA, TYPES, DIAG](../../LANGUAGE.md)

## Acceptance

- Decode integer fields from exact JSON numbers. For an `Int` or `Int?` field, the JSON token `1.00000000000000001` makes the whole record cast yield `none` under `as?` and panic under `as`, including after suspension. Only missing or null optional fields become `none` inside a successful record.
- Decode `({ "id": 7, "extra": 0 }) as User` for a record with Int id and optional name. Ignore extra fields, turn absent or null optional fields into none.
- Missing required or malformed nested list items panic under `as` and yield none under `as?`. Reject a handle-bearing target even for a safe cast.

## Compatibility and limits

Report the expected type, observed kind and failing path on strict mismatch without raw payloads. Optional mismatch returns no diagnostic value. A general decoder is deferred.
