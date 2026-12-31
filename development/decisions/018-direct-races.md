# RFC 018 — Keep direct race decisions through recovery

**2026-12-31 · Accepted after independent review, PR 107 review and JVM verification for [035](../versions/035-direct-races/README.md)**

[§6.4 and §6.7 at 2f7998c](https://github.com/geomagilles/relang/blob/2f7998c36a0aea254ccd329a4e5dd7771f2c1ce8/specs/v0.1/relang-spec-v0.1-canonique.md#64-composition)
require a stable direct winner and live losers. A result alone cannot
distinguish equal successes or prove which direct child won.
Follow [policy 05](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md)
and amend [RFC 016](016-explicit-cancellation.md) and
[RFC 017](017-step-composites.md).

## Representation

Use worker snapshot 7 and module tag ReLang-step/15/truffle-25.6.5.1.
At StepState field 14 keep one ordered ledger of joins and races.
Add bool race at StepJoin field 8. For races, winner at field 6 is the
first successful direct child, ordered by durable resolution then operand
position. An all-failed race has no winner and retains its failure digest
at field 7. Preserve every position in the ordered causes, including
duplicate aliases. Reject missing or inconsistent decisions. Preserve
settlements across terminal panic and never reopen a closed owner.
Propagated successes share the triggering resolution order, including
joins. A composite formed after its operands settled gets a fresh order.
Failures keep distinct orders. Count distinct orders in resolution_count.

Remove automatic loser withdrawal. A decision alone never requests
cancellation. Reject incompatible legacy cancellation state. Keep
explicit requests and owner closure distinct through acknowledgement.
After cancellation or panic, recording late evidence updates primitive
outcomes without settling detached groups, including after reload.

## Compatibility and rollback

Reject older and newer tags and mismatched builds before evaluation.
Deploy the runtime, hosts, compiler and bindings together. Keep archived
runtimes with their stores for recovery and rollback. Never relabel
existing state. Record tag refusal, crash recovery, repeated causes and
late delivery checks before acceptance. Maintainers update
[08](../../specs/v0.1/contracts/08-snapshot-v1.md) and
[10](../../specs/v0.1/contracts/10-runtime-compatibility.md) separately.

## 2026-12-31 JVM evidence

- [StepProgramTest](../../relang-core/src/test/java/com/relang/bytecode/StepProgramTest.java)
  and OrderedProductTest reject older and newer tags and mismatched builds.
  [StepRaceTest](../../relang-core/src/test/java/com/relang/bytecode/StepRaceTest.java)
  checks switched winners, shared resolution positions, nested failures,
  depth accounting and terminal panic reconstruction.
- [GoldenRecoveryTest](../../relang-runner/src/test/java/com/relang/nodes/GoldenRecoveryTest.java)
  restores a nested race between replies in fresh processes. EngineReplayTest
  and DeterministicTableTest reject impossible ties while preserving a
  successful child's shared position through both worker codecs.
- Built the JVM runner from 0ae42b5 in isolation. Each version suspended
  on a race between two timers. Each rejected the other version's
  protobuf snapshot with RL3006 without changing the saved bytes.
  Each original runner resumed its own file and returned 42.
