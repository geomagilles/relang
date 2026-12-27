# 004 — Located diagnostics across hosts

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a`

[§10.3](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#103-compiler-and-editor-diagnostics) · [§3.6](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#36-panic) · [Grammar](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/ReLangV01.g4)

**Requires** 000

**Inventory** [DIAG, EDIT, SRC](../../LANGUAGE.md)

## Acceptance

- A wrong annotation in `let n: Int = "oops"` identifies the same token and rule in the CLI and the packaged editor.
- Repeat after an emoji and a CRLF. A malformed nested expression must not offer an edit that changes the surrounding statement.

## Compatibility and limits

Preserve RL codes. Limit fixes to proven behavior-preserving edits. Never insert waits, propagation, fallback, forced unwrap, cancellation, compensation or wildcard arms.
