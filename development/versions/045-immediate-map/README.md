# 045 — Sequential map with suspending bodies

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8`

[§5.2](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#52-inline-lambdas) · [§6.1](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#61-effect-boundary) · [§9.1](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§10.1](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#101-statement-and-brace-boundaries) · [§10.3](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#103-compiler-and-editor-diagnostics) · [Grammar](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/ReLangV01.g4)

**Requires** 036, 038, 068

**Inventory** [LIST, BIND, CALL, SAVE](../../LANGUAGE.md)

## Acceptance

- `[1, 1].map { it + 1 }` yields two 2s. A body can update an outer var, queue a request and await it. Restore the active position and result prefix.
- Empty input skips effects. Nested catch return exits the enclosing function. A named helper returns locally. Reject cross-lambda loop control and stored lambdas.

## Compatibility and limits

No automatic parallelization. Compare mapping requests first with waiting inside each iteration. Test mixed handle branches and child creation. Extend to compensation once available.

RL2031 applies to a fresh action request under §5.2. Follow the distinction
between sending a request and starting a child in §6.1. ADR 9.1 describes
the broader risk of serializing work. A child awaited in each body also
runs sequentially, but does not itself issue an action request in the parent.
Cover that order in the step example and keep the warning silent for spawn.
