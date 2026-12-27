# 004 — Located diagnostics across hosts

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76`

[§10.3](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#103-compiler-and-editor-diagnostics) · [§3.6](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#36-panic) · [Grammar](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/ReLangV01.g4)

**Requires** 000

**Inventory** [DIAG, EDIT, SRC](../../LANGUAGE.md)

## Acceptance

- A wrong annotation in `let n: Int = "oops"` identifies the same token and rule in the CLI and the packaged editor.
- Repeat after an emoji and a CRLF. A malformed nested expression must not offer an edit that changes the surrounding statement.

## Compatibility and limits

Preserve RL codes. Limit fixes to proven behavior-preserving edits. Never insert waits, propagation, fallback, forced unwrap, cancellation, compensation or wildcard arms.
