# 026 — Runtime-owned failures and root outcomes

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `3195b864788809ef6384afd13fcf26a0c424f2ac`

[§7.1](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#71-unique-type) · [§7.2](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#72-business-and-infrastructure-outcomes) · [§3.5](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#35-execution-lifecycle-and-host-operations) · [Failure §2](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-failures-proposal.md#2-core-types) · [Failure §3](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-failures-proposal.md#3-action-families-language-level) · [Failure §4.8](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-failures-proposal.md#48-root-boundary) · [Failure §5.1](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-failures-proposal.md#51-language-vs-runtime-diagnostics)

**Requires** 022, 025

**Inventory** [FAIL, DATA, HOST, STEP](../../LANGUAGE.md)

## Acceptance

- Preserve two distinct failed action identities across replay instead of manufacturing failures with `none!`.
- Return a runtime failure inline without changing its ID. A top-level failure closes as Failed. The same value inside a list closes as Completed. A business decline stays data.
- Reject forged constructors, cyclic causes, missing source IDs and invalid action family pairs on decode. Metadata participates in equality.
- For every variant verify metadata and required fields on creation, transfer and restore. For nested causes preserve execution and parent references. Test a malformed action error bearing the correct family name as well as a mismatched family.

## Compatibility and limits

Replace ValueFailed, free constructors and wire strings only with explicit mapping or incompatibility. Never guess a missing source. Use one entry per distinct failed correction in the RFC. Full cancellation-reason conformance remains open until 035 removes the last legacy producer.
