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

## Declaration metadata amendment

**2026-12-30 · Accepted by delegation subject to recovery checks and review in [PR #89](https://github.com/geomagilles/relang/pull/89).**

[§4.5 at 2c307b3](https://github.com/geomagilles/relang/blob/2c307b3b76f79ced8fe517919d0e904a5884f753/specs/v0.1/relang-spec-v0.1-canonique.md#45-named-data)
replaces the declaration model of 017. A record may belong to several
transparent aliases. Storing one parent would misrepresent that relationship.
This amends the declaration invariant above for 017 and 025 under the
[snapshot policy](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md).

Keep the byte layout of `ReLang-step/10` in the module table, binding
descriptors and decoder operands. Each declaration writes its UTF name,
UTF kind (`RECORD` or `SIGNAL`), a reserved empty UTF string and the
existing field count and fields. Removing the slot would shift the count.
Reject `SEALED`, any unknown kind and any nonempty reserved string on
read. Never infer a parent or discard unexpected metadata. Union values
retain their concrete qualified names. The transfer rules for `Failure`,
the checkpoint fields, wire tags and runtime ABI remain unchanged.

The matching-build rule in [004](004-matching-build.md) applies in both
directions. Readers reject a different build before decoding instructions.
This pre-release admits no mixed-build rollout or conversion. Deploy the
compiler and runtime together, recompile sources for new executions and
keep the original artifacts and stores for a paired rollback. A rejected
load must leave the journal untouched and issue no commands.

[StepProgramTest](../../relang-core/src/test/java/com/relang/bytecode/StepProgramTest.java)
checks current round trips, mismatched build identity, removed and future
kind markers and a nonempty slot using current-build fixtures.
[GoldenRecoveryTest](../../relang-runner/src/test/java/com/relang/nodes/GoldenRecoveryTest.java)
restores concrete tags through unions in fresh processes with JSON and
Protobuf. [InboxCrashTest](../../relang-runner/src/test/java/com/relang/nodes/InboxCrashTest.java)
checks interruption, single consumption and retention of prepared input
on incompatible reads. The separate canonical work for contracts 08 and
10 described above remains open.
