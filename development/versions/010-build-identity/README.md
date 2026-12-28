# 010 — Resume the matching build

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5`

[§3.3](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-spec-v0.1-canonique.md#33-resume) · [§3.4](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-spec-v0.1-canonique.md#34-code-and-snapshot-compatibility) · [Failure §5.2](https://github.com/geomagilles/relang/blob/56b2ac976c90ac122bc8fc2cb0a5acc82556a6a5/specs/v0.1/relang-failures-proposal.md#52-scheduling-and-versioning-notes)

**Requires** 009

**Inventory** [SAVE, STEP, HOST](../../LANGUAGE.md)

## Acceptance

- Restore a suspended imported call on its original build. Changing a linked signature or compiled dependency refuses resume with `IncompatibleCode`.
- For a missing build or unsupported format preserve the snapshot byte for byte. Restoring the original build resumes once without a premature send.

## Compatibility and limits

Review the compatibility RFC. Validate saved format independently of code and ABI. Incompatibility is a host diagnostic. Never fabricate missing state or reopen a terminal run.
