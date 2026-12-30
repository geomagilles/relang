# RFC 015 — Preserve successful opaque replies

**2026-12-30 · Accepted for [027](../versions/027-fallible-defaults/README.md)**

The [failure rules at the 027 pin](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-failures-proposal.md#42-handling-failures)
select the backup only for a top-level failure. After `await h catch 0`,
the result of an untyped provider is still opaque, but neither continuing
path can produce a top-level failure. Erasing that distinction on suspension
lets an incompatible checkpoint invalidate the checker's guarantee.

Accepted under delegated authority after independent and [Claude review](https://github.com/geomagilles/relang/pull/99) and passing recovery and refusal tests.

## Descriptor and recovery

Amend [014](014-runtime-failures.md) for compiled modules. Use
`ReLang-step/12/truffle-25.6.5.1`. Encode an unrestricted opaque success
as the UTF type name `SuccessfulUnknown` without payload. Retain the
existing `Unknown` for unrestricted replies that can fail. The new type
accepts the same local values except a top-level failure. It permits
absence and containers with nested failures. A fallback that can fail
retains a failure alternative. Validate the entire slot type on resume,
including after reloading the compiled program. Reject unauthorized
writes to a success-only slot.

The existing branch, type test and copy operations record the fallback
choice in control flow. A suspended backup resumes at its own site.
JSON and Protobuf values, worker snapshots and the step ABI retain their
existing envelopes. Matching-build checks and the module digest still
bind a checkpoint to the code that created it.

## Deployment and refusal

Deploy compiler and consumers together. Refuse older and unknown module
tags before evaluating the program. Keep original bytes and matching
binaries for rollback. Never relabel a module or rewrite a checkpoint.
Under [policy 05](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md),
require version refusal, rejection of a substituted failure and recovery
of valid saved values across suspended calls, worker restarts and step
events. Record [verification](../versions/027-fallible-defaults/verification.md)
before acceptance. Canonical updates to
[08](../../specs/v0.1/contracts/08-snapshot-v1.md) and
[10](../../specs/v0.1/contracts/10-runtime-compatibility.md) remain separate
maintainer work.
