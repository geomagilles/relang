# 059 — Complete the source migration

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `3195b864788809ef6384afd13fcf26a0c424f2ac`

[§3.4](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#34-code-and-snapshot-compatibility) · [§5.3](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#53-modules) · [§10.1](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#101-statement-and-brace-boundaries) · [§10.2](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#102-strings-and-expressions) · [§12](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#12-out-of-scope-in-v01) · [Grammar](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/ReLangV01.g4)

Use the [issue 91 update](../../ROADMAP.md#decisions-from-issue-91) for the current grammar, assignment and diagnostic rules.

**Requires** 014, 024, 047, 051, 054, 055

**Inventory** [SRC, DIAG, EDIT, HOST](../../LANGUAGE.md)

## Acceptance

- Replay the ADR 10.6 migration on both sides of ±2⁶³. Replace code relying on machine overflow or parse absence with explicit domain guards.
- Migrate each 000 example to a declaration-only .relang module, named entry and explicit waits. Run the converted corpus through launchers, runner and packaged IDEs.
- Preserve the [statement separator rule](../../proposals/statement-separators.md). Accept `let x = 1; x` and reject `let x = 1 x` in function bodies. The pinned grammar predates this decision. Reconcile the canonical amendment before claiming parity.
- Verify that [066](../066-remove-checkpoint-and-helpers/README.md) removed the manual `checkpoint` statement and the built-ins `resolved(value)` and `pending()`. Check diagnostics for all three and confirm they remain absent from editor suggestions and working examples.
- Reject obsolete propagation and script-only forms with actionable locations. An old suspended build remains resumable on its archived runtime.

## Compatibility and limits

Retire a legacy path only after approved replacement and parity evidence. Escalate any missing successor as a separate increment. No automatic snapshot or ambiguous source rewrite.
