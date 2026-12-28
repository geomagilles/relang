# 008 — Run a named module function

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5`

[§5.3](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-spec-v0.1-canonique.md#53-modules) · [§3.5](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-spec-v0.1-canonique.md#35-execution-lifecycle-and-host-operations) · [Grammar](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/ReLangV01.g4)

**Requires** 001, 003, 007

**Inventory** [SRC, CALL, HOST, EDIT](../../LANGUAGE.md)

## Acceptance

- Starting `orders.total` from `orders.relang` under a source root returns 3 for `const N = 3` and `fn total(): Int = N`.
- Reject top-level execution in modules, interpolated constants, invalid path segments and unknown entry functions before any commands.

## Compatibility and limits

Add .relang and a script-to-function migration example. Keep the .re launcher usable until 059. One evolving source dialect, no keyword or worker-based version selection.
