# RFC 013 — Transfer contracts in compiled programs

**2026-12-30 · Accepted by delegation for 025 after JVM and native recovery checks.**

[§4.6 at 2f7998c](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#46-durability-and-transfer)
requires recursive validation even for unused alternatives. A result-only
record need never occupy a saved slot. The previous compiled entry descriptor
could validate its arguments but omitted the result contract. An execution
could therefore reopen with a different numeric alternative in a result,
a pending command or a reply and continue with incorrect data.

## Artifact and admission

Extend [002](002-named-entry-contracts.md) and [003](003-linked-module-bundles.md)
under the [snapshot policy](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md).
The exact module tag becomes `ReLang-step/10/truffle-25.6.5.1`. After the
resume points, the declaration table covers the linked program, including
records used only at a host boundary. Keep the existing declaration encoding,
with sorted names and fields. Write the selected result type using the
existing type encoding before numeric requirements. Scripts use their
checked result. The module digest covers both additions.

This costs space for declarations unreachable through saved slots. It lets
a worker validate values without parsing sources at load or trusting the
sender's choice of record tag. Dynamic calls still have no fixed reply
signature. Check the actual data, including every declared field of each
record. A dynamic scalar carries its own tag. Typed positions require
the exact numeric alternative. Keep references local to the owning table.

## Recovery and rollout

Worker 5, step snapshot 6, runner 7, ABI 3 and RLS3 stay fixed. Preserve
the original journal and refuse incompatible artifacts before effects.
Deploy matching compiler and runtime together for fresh runs. Roll back
as a pair with the original artifacts and stores. Never retag existing bytes.
There is no migration or mixed-version support in this pre-release.

[025 evidence](../versions/025-transfer-boundary/verification.md) tracks
wrong-tag rejection, same-build crash and reopen checks, forged input,
unchanged committed state and a valid retry through the external host.
These checks passed on macOS arm64. Canonical updates to
[contract 08](../../specs/v0.1/contracts/08-snapshot-v1.md)
and [contract 10](../../specs/v0.1/contracts/10-runtime-compatibility.md)
remain separate maintainer work.
