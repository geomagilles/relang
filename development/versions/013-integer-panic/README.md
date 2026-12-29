# 013 — Exact integers and terminal panic

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `3195b864788809ef6384afd13fcf26a0c424f2ac`

[§3.6](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#36-panic) · [§4.1](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#41-values-and-literals) · [§3.5](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#35-execution-lifecycle-and-host-operations)

[ADR 10.2](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/design-decisions.md#adr-102--require-explicit-numeric-conversions)

**Requires** 065

**Inventory** [NUM, OPS, FAIL, DIAG, SAVE](../../LANGUAGE.md)

## Acceptance

- A breached profile yields `Suspended(ResourceLimit)` even before the first checkpoint. Resume under the same profile leaves the diagnostic intact. Cancellation still closes the execution.
- Keep Duration and Timestamp within signed 64-bit milliseconds. Scale literals exactly, accept `-9223372036854775808ms` and reject `9223372036854776s` during compilation. Strict time overflow and duration division by zero panic at the evaluated operator (§4.1).
- `-7 / 3` yields −2 and `-7 % 3` yields −1. With sufficient resources, −2⁶³ divided by −1 and negated −2⁶³ both yield 2⁶³. The remainder is zero. Reject mixed numeric arithmetic in either order. Compare `7 / 2` (3), `7.0 / 2.0` (3.5) and invalid `7 / 2.0`. Keep direct comparisons separate until 022.
- Accept literals of either sign beyond 64 bits. Test exact addition, subtraction and multiplication across both signed boundaries. Integer division and remainder by zero commit `Panicked(panicId)`. Float division retains IEEE semantics.

## Compatibility and limits

Reject over-budget start and signal arguments before admission. Pin the execution profile (§9.3). With a 64-bit magnitude budget, accept 2⁶⁴ − 1 and reject a literal of 2⁶⁴. Adding one to the former stops the transition with a host diagnostic. Preserve committed state and input, publish no new commands and block automatic retries.

Migrate programs relying on wraparound or overflow panic. Change code identity even for small saved values. Follow accepted [RFC 007](../../decisions/007-arbitrary-integer-snapshots.md) for integer persistence. Apply the accepted recovery and wire format amendment. Require a separate RFC for terminal panic records before changing persisted formats (§3.4). Allow host correction only for a proven invalid uncommitted reply under the amendment. Reject noninteger remainder. No catch, automatic retry, explicit panic primitive or guest repair.
