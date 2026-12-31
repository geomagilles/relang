# 037 — Typed actions and captured delivery policy

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `3195b864788809ef6384afd13fcf26a0c424f2ac`

[§6.1](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#61-effect-boundary) · [§7.2](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#72-business-and-infrastructure-outcomes) · [§9.3](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#93-policy-visibility) · [§9.4](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#94-runtime-diagnostics) · [Failure §3](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-failures-proposal.md#3-action-families-language-level) · [Failure §4.1](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-failures-proposal.md#41-leaf-failure-creation) · [Failure §5.2](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-failures-proposal.md#52-scheduling-and-versioning-notes)

**Requires** 033, 067, 075

**Inventory** [WORK, FAIL, CALL, STEP](../../LANGUAGE.md)

## Acceptance

- A bad deployment deadline suspends the owner with `InvalidPolicy` before handle creation or dispatch. Retain oversized replies under `Suspended(ResourceLimit)` without retry.
- A local payments.charge binding returns Receipt or Declined as successful data. A provider outage creates ActionFailed with the declared family error.
- Reject an impossible family at compile time when known and at the host boundary otherwise. Default to one attempt. A per-operation override wins over its family.
- Execute the §11 charge module with an approved receipt, a decline and a transport failure. Confirm a known business refusal never triggers the infrastructure fallback.

## Compatibility and limits

Provide a typed migration from request and dispatch helpers. Use deterministic providers. Avoid language retry syntax and claims about arbitrary remote services.
