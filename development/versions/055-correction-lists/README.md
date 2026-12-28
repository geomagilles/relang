# 055 — Preserve every corrective error

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8`

[§6.9](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#69-explicit-compensation) · [§7.1](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#71-unique-type) · [§9.4](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#94-runtime-diagnostics) · [§10.3](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#103-compiler-and-editor-diagnostics) · [Failure §2.4](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-failures-proposal.md#24-invariants-normative) · [Failure §4.9](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-failures-proposal.md#49-compensation-failures)

**Requires** 053

**Inventory** [FAIL, JOIN, LIST, SAVE](../../LANGUAGE.md)

## Acceptance

- One handler returning [refund, release, refund] observes two distinct corrections, waits for both and orders errors by target then declared position. An empty list requires no correction.
- A known corrective join warns and exposes only its decisive cause. A product type alone warrants no warning. Preserve the original failure and nested causes across restart.

## Compatibility and limits

Several entries can share a forward ID. Deduplicate mixed corrective handles per target. Keep the original argument type for a handler registered before widening. No shared cross-handler limits.
