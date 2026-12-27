# 030 — Show transitive suspension and purity

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76`

[§3.1](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#31-principles) · [§5.1](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#51-named-functions) · [§5.2](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#52-inline-lambdas) · [§10.3](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#103-compiler-and-editor-diagnostics)

**Requires** 028

**Inventory** [CALL, EDIT, DIAG, SAVE](../../LANGUAGE.md)

## Acceptance

- An ordinary call to a helper that can await retains all caller frames. Hover exposes inferred suspension through mutually recursive functions and fallbacks.
- No modifier or extra await is needed. A hidden effect disqualifies a pure call and an unproven effect cannot pass a restricted context.

## Compatibility and limits

Preserve ordinary calls and unused values. Extend summaries in every later operator slice, including deferred bodies separately from registration.
