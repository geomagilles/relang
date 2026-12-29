---
name: durability
description: Investigate or test ReLang checkpoint, snapshot and resume correctness, including evaluation order, lost state and repeated effects.
---

# Verify execution continuity

Keep `specs/` read-only. For new snapshot RFCs or amendments to contracts 08 and 10,
follow [the review and evidence requirements](../../../development/decisions/README.md).

Trace the affected expression through `BytecodeLowering`, `BytecodePlan`, `BytecodeCompiler` and `BytecodeProgram`. Identify the resume site, live slots in each `FrameState` and awaitables in `ResumableState`. Consult `specs/v0.1/contracts/05-snapshot-rfc-policy.md` before changing persisted invariants.

Distinguish event-driven `StepState` with its exact module and compatible runtime from managed worker checkpoints. Check `StepProgramTest` in `relang-core` for the former and `GoldenRecoveryTest` and `DurableWorkerTest` in `relang-runner` for the latter. Restore managed checkpoints together with their sibling `<checkpoint>.inbox` journals, matching build, source and bindings. Verify the pair across interrupted writes, including original event time and command identities.

Run JVM restore checks in standard verification. Use [`$native`](../native/SKILL.md)
for native continuation, native interpreter and compiled program recovery checks.

1. Establish a reference trace with fixed inputs, time and events. For mandatory suspension use ordinary in-memory continuation as the control.
2. Suspend on real operations. Use a timer with a controlled clock, a receive with a matching signal or a request with a test provider. In compiled steps, await a named dispatch. Deliver one event per transition and verify the saved wait ID before resuming. Exercise each relevant suspension boundary, including nested calls, partially evaluated arguments, branches, loop iterations and failure propagation. Use distinguishable values and effect counters to expose recomputation.
3. Serialize through the public codec, discard live execution objects and restore in a fresh process. Repeat over multiple suspensions. Compare results, failures, locals observable after resume, command identities, order and effect counts with the control.
4. For outstanding work, restore before event delivery and after a committed transition. Check correlation and duplicate handling under the documented delivery guarantees.
5. Check malformed state and safe refusal of incompatible input. Exercise older fixtures only when the supported format policy or the user requires it. Preserve matching-build restart tests and follow the RFC process for persisted invariants.

For review requests report the first divergent transition and missing regression cases. For implementation requests add reproducing tests and repair state handling at its owner. Distinguish in-memory coverage from verified cross-process restoration.
