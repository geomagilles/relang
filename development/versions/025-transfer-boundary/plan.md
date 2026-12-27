# 025 — Recursive transfer checks

- [ ] Start from [StepProgramTest](../../../relang-core/src/test/java/com/relang/bytecode/StepProgramTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Share recursive checks across signatures, actual host inputs and state restoration. Exercise worker codecs and the external native consumer with malformed data.
- [ ] Recheck 005 with a wrong numeric alternative in a nested external payload. Verify the original typed data survives both codecs. Reject a mismatch before accepting input or invoking a handler.
- [ ] Reject an inactive handle-bearing member of a sealed group even though the group itself has no fields. Recheck before accepting host input or transferring a result.
- [ ] Run `./gradlew :relang-core:test --tests '*.StepProgramTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
