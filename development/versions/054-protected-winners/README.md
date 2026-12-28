# 054 — Compensate only losing paths

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8`

[§6.4](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#64-composition) · [§6.8](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#68-selecting-from-a-list) · [§6.9](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#69-explicit-compensation) · [§9.1](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§3.6](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#36-panic) · [§9.4](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#94-runtime-diagnostics) · [§10.3](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#103-compiler-and-editor-diagnostics)

**Requires** 053

**Inventory** [JOIN, WORK, SAVE](../../LANGUAGE.md)

## Acceptance

- For `(flight and a) or (flight and b)`, a win on the left protects flight and a. `compensateLosers()` corrects only a registered losing b.
- A failed race has no protected winner. Reject a provably invalid receiver. Otherwise panic on a non-race or undecided receiver before any cancellation, even when its source is hidden.

## Compatibility and limits

Show protected identities and warn about still-uncovered winners at failure returns. Gate winning earliest paths separately in 057. Do not wait for an undecided race.
