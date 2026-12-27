# 035 — Stable winners without implicit cancellation

- [ ] Start from [handles/race](../../../conformance/handles/race/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Restore winners and ordered causes under equal clock readings. Test `await a or b catch return`, nested products and explicit withdrawal before another reply.
- [ ] Remove automatic race cancellation and the final `sibling` reason producer, including worker acknowledgement paths. Test requested and owner through live producers. Round-trip parent and compensation with typed codec fixtures here. Require live tests in 042 and 052–053 respectively. Verify rejection of incompatible old state before dispatch and restore on the archived runtime.
- [ ] Exercise a decision while waiting elsewhere. A pending loser may receive a signal before the owner can issue cancel. Compare with an immediately resumed caller withdrawing a private receive. Never automatically rewrite a shared graph or promise equivalent timing. Restructure the workflow or require a reviewed behavior change before migration.
- [ ] For a losing external action, verify that a late success remains observable and the committed winner survives recovery. Recheck the blocked-caller case under 038.
- [ ] For `a or (b and (c or d))`, deliver C then B across a process restart. Observe the direct winning join and then the original C through the retained inner race. Collect the product once without recreating a composite.
- [ ] For `x = a or a` and `y = x or x` fail a once and restore the nested aggregate. Keep duplicate operand positions with identical embedded IDs and metadata. Enforce the 026 conflicting-ID rejection.
- [ ] Repeat the mixed graph from 034. After a wins, deliver b, restart and deliver c. Require a completed join with no sibling cancellation and the original winner.
- [ ] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
