# 059 — Complete the source migration

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8`

[§3.4](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#34-code-and-snapshot-compatibility) · [§5.3](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#53-modules) · [§10.1](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#101-statement-and-brace-boundaries) · [§10.2](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#102-strings-and-expressions) · [§12](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#12-out-of-scope-in-v01) · [Grammar](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/ReLangV01.g4)

**Requires** 014, 024, 047, 051, 054, 055

**Inventory** [SRC, DIAG, EDIT, HOST](../../LANGUAGE.md)

## Acceptance

- Migrate each 000 example to a declaration-only .relang module, named entry and explicit waits. Run the converted corpus through launchers, runner and packaged IDEs.
- Reject obsolete propagation, script-only forms, semicolons and manual checkpoint syntax with actionable locations. An old suspended build remains resumable on its archived runtime.

## Compatibility and limits

Retire a legacy path only after approved replacement and parity evidence. Escalate any missing successor as a separate increment. No automatic snapshot or ambiguous source rewrite.
