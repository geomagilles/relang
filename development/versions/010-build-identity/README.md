# 010 — Resume the matching build

[Roadmap](../../ROADMAP.md) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8`

[§3.3](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#33-resume) · [§3.4](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#34-code-and-snapshot-compatibility) · [Failure §5.2](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-failures-proposal.md#52-scheduling-and-versioning-notes)

**Requires** 009

**Inventory** [SAVE, STEP, HOST](../../LANGUAGE.md)

## Acceptance

- Restore a suspended imported call on its original build. Changing a linked signature or compiled dependency refuses resume with `IncompatibleCode`.
- For a missing build or unsupported format preserve the snapshot byte for byte. Restoring the original build resumes once without a premature send.

## Compatibility and limits

Review the compatibility RFC. Validate saved format independently of code and ABI. Incompatibility is a host diagnostic. Never fabricate missing state or reopen a terminal run.
