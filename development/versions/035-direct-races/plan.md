# 035 — Stable winners without implicit cancellation

- [x] Start from [handles/race](../../../conformance/handles/race/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [x] Restore winners and ordered causes under equal clock readings. Test `await a or b catch return`, nested products and explicit withdrawal before another reply.
- [x] Remove automatic race cancellation and the final `sibling` reason producer, including worker acknowledgement paths. Test requested and owner through live producers. Round-trip parent and compensation with typed codec fixtures here. Require live tests in 042 and 052–053 respectively. Verify rejection of incompatible old state before dispatch and restore on the archived runtime.
- [x] Exercise a decision while waiting elsewhere. A pending loser may receive a signal before the owner can issue cancel. Compare with an immediately resumed caller withdrawing a private receive. Never automatically rewrite a shared graph or promise equivalent timing. Restructure the workflow or require a reviewed behavior change before migration.
- [x] For a losing external action, verify that a late success remains observable and the committed winner survives recovery. Recheck the blocked-caller case under 038.
- [x] For `a or (b and (c or d))`, deliver C then B across a process restart. Observe the direct winning join and then the original C through the retained inner race. Collect the product once without recreating a composite.
- [x] For `x = a or a` and `y = x or x` fail a once and restore the nested aggregate. Keep duplicate operand positions with identical embedded IDs and metadata. Enforce the 026 conflicting-ID rejection.
- [x] Repeat the mixed graph from 034. After a wins, deliver b, restart and deliver c. Require a completed join with no sibling cancellation and the original winner.
- [x] Run `./gradlew conformanceJvm` and the new focused tests.
- [x] Run `conformanceNative` and the host cases on [merged 036](../036-positional-await/verification.md#combined-native-qualification).
- [x] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).

## Language Guide coverage

- [Racing](../../../relang-docs/topics/reference-coordination.md#racing-for-the-first-success)
  covers direct selection, collection, the hidden source diagnostic,
  equal results, shared-event ties and nested winners after restart.
- [Failure](../../../relang-docs/topics/reference-coordination.md#inspecting-a-failed-group)
  covers repeated causes. [Explicit cancellation](../../../relang-docs/topics/reference-coordination.md#canceling-before-a-signal-arrives)
  compares immediate withdrawal and a signal consumed during another wait.
- [Step replies](../../../relang-docs/topics/reference-step.md#racing-commands)
  and [the ledger](../../../relang-docs/topics/reference-state-format.md#step-protocol)
  cover equal replies and order accounting. [Editors](../../../relang-docs/topics/reference-editors.md)
  explains the diagnostic for removed operand inspection.
