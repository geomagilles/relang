# 060 — Verify v0.1 end to end

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `3195b864788809ef6384afd13fcf26a0c424f2ac`

[§1](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#1-objective) · [§2](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#2-core-choices) · [§11](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#11-short-canonical-example) · [§12](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-spec-v0.1-canonique.md#12-out-of-scope-in-v01) · [Grammar](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/ReLangV01.g4) · [Failure §6](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-failures-proposal.md#6-examples) · [Failure §7](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-failures-proposal.md#7-type-signatures) · [Failure §5](https://github.com/geomagilles/relang/blob/3195b864788809ef6384afd13fcf26a0c424f2ac/specs/v0.1/relang-failures-proposal.md#5-inspection-helpers-runtime-api)

Use the [issue 91 update](../../ROADMAP.md#decisions-from-issue-91) for the current grammar, assignment and diagnostic rules.

**Requires** 056, 057, 058, 059, 074, 098

**Inventory** [HOST, WORK, STEP, DIAG, EDIT](../../LANGUAGE.md)

## Acceptance

- Require ADR 10.6 on the candidate. Accept 2⁶³ as a literal and as the quotient of −2⁶³ and −1 under a sufficient profile.
- Run approval, payment, nested spawn, capped fetchBatch and booking correction on the same release candidate. Compare results, traces, failure trees and restored state on all applicable hosts.
- Include empty batches, denial, outage, interrupted commit, unsafe resend, canceled work, incompatible build and missing artifact. Any unresolved required gap keeps readiness open.

## Compatibility and limits

Verify all dependencies on one candidate and record residual scope. Language v0.1 is independent of ABI numbers and tags. Publication and tagging require a separate request.
