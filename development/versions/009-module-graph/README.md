# 009 — Imports, visibility and re-exports

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8`

[§5.3](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#53-modules) · [Grammar](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/ReLangV01.g4)

**Requires** 008

**Inventory** [SRC, CALL, DATA, EDIT](../../LANGUAGE.md)

## Acceptance

- `import price as cost from shop.items` calls the exported function. Test wildcard namespace aliases and an explicit re-export through a third file.
- Reject missing from paths, duplicate modules, cycles, private access through a re-export and ambiguous wildcard names.

## Compatibility and limits

Keep single-file lookup. Invalidate state on dependency changes before resuming multi-file programs. Reject incompatible source bundles before any dispatch.
