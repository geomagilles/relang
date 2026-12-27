# 013 — Checked integers and terminal panic

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76`

[§3.6](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#36-panic) · [§4.1](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#41-values-and-literals) · [§3.5](https://github.com/geomagilles/relang/blob/16e6f859c4323dc5f6ffd6d51b6cd28c8305dc76/specs/v0.1/relang-spec-v0.1-canonique.md#35-execution-lifecycle-and-host-operations)

**Requires** 012

**Inventory** [NUM, OPS, FAIL, DIAG](../../LANGUAGE.md)

## Acceptance

- `-7 / 3` yields −2 and `-7 % 3` yields −1. Minimum Int remainder −1 is zero. Mixed arithmetic promotes before evaluation.
- Minimum Int divided by −1, negation overflow, checked addition, subtraction, multiplication and zero divisors commit `Panicked(panicId)`. Float division retains IEEE semantics.

## Compatibility and limits

Explicitly migrate programs relying on wraparound. Reject noninteger remainder. No catch, automatic retry, explicit panic primitive or repair.
