# RFC 017 — Preserve direct joins in step execution

**2026-12-31 · Accepted after independent review, PR 106 review and JVM verification for [034](../versions/034-direct-joins/README.md)**

[§6.4 at 2f7998c](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#64-composition)
requires an identity, direct edges and a stable decision for a join.
The dispatch ledger alone cannot prove which failure decided a join
after the last alias disappears. Flattening bound intermediates loses
their identity. Follow [policy 05](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md)
and [RFC 014](014-runtime-failures.md).

## Proposed representation

Use module tag ReLang-step/14/truffle-25.6.5.1. Preserve the existing
dispatch ledger and add repeated StepJoin joins at StepState field 14.
StepJoin stores string id (1), int64 ordinal (2), int64 created_at (3),
repeated string children (4) with duplicates, int64 resolution_order (5,
zero while pending), string winner (6, failed child ID) and bytes
failure_digest (7, SHA-256 of the canonical aggregate failure).
Derive successful products from the children. Freeze pending step joins
when the owner closes. Late replies update only the primitive ledger.
A managed worker can settle discarded joins while recording late
evidence. Neither host reopens a closed owner. A terminal panic outside
the snapshot budget with settlements and prior joins carries optional
int64 StepResponse.join_resolution_time (10). Reapply those settlements
at that timestamp to recover the decision order without guest execution. Include composite decisions in resolution order.
Verify the earliest failed operand and single cause, source order for
successful products, child membership and consistency with live handles.
Do not publish composites as external commands. Each accepted reply
propagates before checking whether the awaited operation is ready.
A saved handle result starts at depth five of 100. Two messages per
product pair leave room for 47 pairs, or 48 flat scalar operands. Reject
statically excessive depth before dispatch. For dynamic graphs, check
the deepest pending use of each child before publishing a batch and on
restore. Check structured successes against that reservation before
admission. Queued receipts retain their original admission. A parked
checkpoint checks actual values, reserving additional space for future
products when publishing new commands. Closed step owners no longer construct products.

A join decision alone never requests sibling cancellation. Owner closure
and explicit cancellation remain independent. Keep races out of the
compiled step until 035. Worker snapshot 6 already retains direct edges
and outcomes. Keep its format and require matching build identity.

## Compatibility and rollout

Reject previous and future tags and mismatched builds. Run backward and
forward refusal checks, corrupt graph and replay tests, and recover after
partial and decisive replies before acceptance. Deploy runtime, compiler,
bindings and host together. Keep outstanding stores paired with their
original builds for rollback. Never relabel a module. Contracts 08 and
10 require separate maintainer updates.

## 2026-12-31 JVM evidence

- [StepProgramTest](../../relang-core/src/test/java/com/relang/bytecode/StepProgramTest.java)
  passed checksCompilerIdentityBeforeLoadingInstructions, including tags
  13 and 15 and a wrong build. [OrderedProductTest](../../relang-core/src/test/java/com/relang/bytecode/OrderedProductTest.java)
  also rejects older product layouts.
- [StepJoinTest](../../relang-core/src/test/java/com/relang/bytecode/StepJoinTest.java)
  passed partial and decisive reply recovery, missing history rejection,
  tampered failure decisions and terminal panic reconstruction. Both the
  tick and failure variants recover the same ledger as in-budget execution.
- [GoldenRecoveryTest](../../relang-runner/src/test/java/com/relang/nodes/GoldenRecoveryTest.java)
  passed replaysEveryQueuedEchoOrder in fresh JVMs for both worker codecs.
  The shared direct-join fixture returns 42 in either reply order.
  [DeterministicTableTest](../../relang-core/src/test/java/com/relang/nodes/DeterministicTableTest.java)
  passed rejection of reordered products and missing live decisions.
