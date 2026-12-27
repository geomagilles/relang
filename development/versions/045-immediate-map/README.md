# 045 — Sequential map with suspending bodies

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a`

[§5.2](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#52-inline-lambdas) · [§6.1](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#61-effect-boundary) · [§9.1](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§10.1](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#101-statement-and-brace-boundaries) · [§10.3](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#103-compiler-and-editor-diagnostics) · [Grammar](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/ReLangV01.g4)

**Requires** 036, 038

**Inventory** [LIST, BIND, CALL, SAVE](../../LANGUAGE.md)

## Acceptance

- `[1, 1].map { it + 1 }` yields two 2s. A body can update an outer var, queue a request and await it. Restore the active position and result prefix.
- Empty input skips effects. Nested catch return exits the enclosing function. A named helper returns locally. Reject cross-lambda loop control and stored lambdas.

## Compatibility and limits

No automatic parallelization. Compare mapping requests first with waiting inside each iteration. Test mixed handle branches and extend to spawn and compensation once available.
