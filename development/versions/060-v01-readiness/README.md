# 060 — Verify v0.1 end to end

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a`

[§1](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#1-objective) · [§2](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#2-core-choices) · [§11](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#11-short-canonical-example) · [§12](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-spec-v0.1-canonique.md#12-out-of-scope-in-v01) · [Grammar](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/ReLangV01.g4) · [Failure §6](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-failures-proposal.md#6-examples) · [Failure §7](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-failures-proposal.md#7-type-signatures) · [Failure §5](https://github.com/geomagilles/relang/blob/1a2bbc080c3632f7fdbcffba4f2a6963f3687b5a/specs/v0.1/relang-failures-proposal.md#5-inspection-helpers-runtime-api)

**Requires** 056, 057, 058, 059

**Inventory** [HOST, WORK, STEP, DIAG, EDIT](../../LANGUAGE.md)

## Acceptance

- Run approval, payment, nested spawn, capped fetchBatch and booking correction on the same release candidate. Compare results, traces, failure trees and restored state on all applicable hosts.
- Include empty batches, denial, outage, interrupted commit, unsafe resend, canceled work, incompatible build and missing artifact. Any unresolved required gap keeps readiness open.

## Compatibility and limits

Verify all dependencies on one candidate and record residual scope. Language v0.1 is independent of ABI numbers and tags. Publication and tagging require a separate request.
