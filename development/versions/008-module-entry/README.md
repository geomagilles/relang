# 008 — Run a named module function

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8`

[§5.3](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#53-modules) · [§3.5](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#35-execution-lifecycle-and-host-operations) · [Grammar](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/ReLangV01.g4)

**Requires** 001, 003, 007

**Inventory** [SRC, CALL, HOST, EDIT](../../LANGUAGE.md)

## Acceptance

- Starting `orders.total` from `orders.relang` under a source root returns 3 for `const N = 3` and `fn total(): Int = N`.
- Reject top-level execution in modules, interpolated constants, invalid path segments and unknown entry functions before any commands.

## Compatibility and limits

Run named `.relang` module examples and keep the `.re` script launcher usable until 059. The pre-release scope excludes migration guides. See [RFC 002](../../decisions/002-named-entry-contracts.md). One evolving source dialect, no keyword or worker-based version selection.
