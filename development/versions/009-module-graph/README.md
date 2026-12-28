# 009 — Imports, visibility and re-exports

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5`

[§5.3](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-spec-v0.1-canonique.md#53-modules) · [Grammar](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/ReLangV01.g4)

**Requires** 008

**Inventory** [SRC, CALL, DATA, EDIT](../../LANGUAGE.md)

## Acceptance

- `import price as cost from shop.items` calls the exported function. Test wildcard namespace aliases and an explicit re-export through a third file.
- Reject missing from paths, duplicate modules, cycles, private access through a re-export and ambiguous wildcard names.

## Compatibility and limits

Keep single-file lookup. Invalidate state on dependency changes before resuming multi-file programs. Reject incompatible source bundles before any dispatch.
