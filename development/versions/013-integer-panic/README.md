# 013 — Checked integers and terminal panic

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8`

[§3.6](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#36-panic) · [§4.1](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#41-values-and-literals) · [§3.5](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#35-execution-lifecycle-and-host-operations)

[ADR 10.2](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/design-decisions.md#adr-102--require-explicit-numeric-conversions)

**Requires** 012

**Inventory** [NUM, OPS, FAIL, DIAG](../../LANGUAGE.md)

## Acceptance

- `-7 / 3` yields −2 and `-7 % 3` yields −1. Minimum Int remainder −1 is zero. Reject mixed numeric arithmetic in either order. Compare `7 / 2` (3), `7.0 / 2.0` (3.5) and invalid `7 / 2.0`. Keep direct comparisons separate until 022.
- Minimum Int divided by −1, negation overflow, checked addition, subtraction, multiplication and zero divisors commit `Panicked(panicId)`. Float division retains IEEE semantics.

## Compatibility and limits

Explicitly migrate programs relying on wraparound. Reject noninteger remainder. No catch, automatic retry, explicit panic primitive or repair.
