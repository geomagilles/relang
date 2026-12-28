# ReLang specifications

Start with the [v0.1 guide](v0.1/README.md). The [canonical draft](v0.1/relang-spec-v0.1-canonique.md),
[grammar](v0.1/ReLangV01.g4) and [failure model](v0.1/relang-failures-proposal.md) define the language target.

## Runtime and recovery

- Read the [runtime contract](v0.1/contracts/01-runtime-contract.md) and [snapshot v1 format](v0.1/contracts/08-snapshot-v1.md) together.
  Both the snapshot format and the [compatibility RFC](v0.1/contracts/10-runtime-compatibility.md) are proposed for review.
- Use the [matrix guide](v0.1/conformance/02-conformance-matrix.md),
  [requirement register](v0.1/conformance/conformance-matrix-v0.1.csv) and
  [recovery scenarios](v0.1/conformance/03-golden-resume-tests.md) for traceability.
  SourceDoc uses filenames across v0.1. Sprint labels identify original requirements and scenarios.
- Follow the [snapshot RFC policy](v0.1/contracts/05-snapshot-rfc-policy.md) and [diagnostic checks](v0.1/conformance/S11-diagnostics-devexp.md).

## Implementation and future work

The [roadmap](../development/ROADMAP.md) owns sequencing and delivery status.
See [current behavior](../development/LANGUAGE.md), [verification evidence](../development/COMPLIANCE.md)
and [implementation decisions](../development/decisions/README.md).
[Exploratory proposals](../proposals/v0.2/README.md) are outside v0.1.
