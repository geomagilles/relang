# 024 — Decode JSON into typed records

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a`

[§4.7](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#47-equality-and-conversions)

**Requires** 021, 023

**Inventory** [VAL, DATA, TYPES, DIAG](../../LANGUAGE.md)

## Acceptance

- Decode `({ "id": 7, "extra": 0 }) as User` for a record with Int id and optional name. Ignore extra fields, turn absent or null optional fields into none.
- Missing required or malformed nested list items panic under `as` and yield none under `as?`. Reject a handle-bearing target even for a safe cast.

## Compatibility and limits

Report the expected type, observed kind and failing path on strict mismatch without raw payloads. Optional mismatch returns no diagnostic value. A general decoder is deferred.
