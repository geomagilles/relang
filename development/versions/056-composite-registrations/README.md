# 056 — Coordinate overlapping registrations

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5`

[§6.9](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-spec-v0.1-canonique.md#69-explicit-compensation) · [§9.1](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [Failure §4.9](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-failures-proposal.md#49-compensation-failures)

**Requires** 055

**Inventory** [JOIN, WORK, FAIL](../../LANGUAGE.md)

## Acceptance

- Register both a composite and a member. Repeat through a second alias, then request compensation from the enclosing graph.
- A duplicate registration on one identity stays invalid. Distinct composite and leaf IDs must survive restart. Compare success, partial failure and cancellation.

## Compatibility and limits

Blocked on the interaction of registrations on different related identities. Do not select precedence or assume both should execute.
