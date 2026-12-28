# 062 — Deterministic transition engine

- [ ] Verify 061 is complete before implementation. Follow [RFC 008](../../decisions/008-unified-execution.md) and the [acceptance cases](README.md#acceptance).
- [ ] Start with GoldenRecoveryTest and the 061 traces. Trap ambient time, random IDs, storage access and provider calls during evaluation.
- [ ] Align duplicate managed confirmations with the 061 logical no-op. Test real redelivery and unchanged bytes, reject conflicting reuse, and keep the original attempt evidence.
- [ ] Extract resolution and continuation decisions from nodes/DurableWorker and bytecode/StepProgram. Give core sole ownership of AwaitableTable, saved operands and closure decisions. Test both evaluators with explicit clocks and ordinals.
- [ ] Propagate one event through all aliases before returning commands. Crash before commit and after commit. Verify partial operands, blockers, EvidenceCommitted on guest failure after a verified receipt with only committed sibling cleanup where supported, sender withdrawal on guest failure and stale withdrawal rejection and surviving eligible sends after successful closure.
- [ ] Iterate with `./gradlew :relang-core:test --tests '*.GoldenRecoveryTest' --tests '*.StepProgramTest'`. Add the new focused tests to the same run.
- [ ] On demand via `$native`, compare compiled JVM and native state and command traces after every event, including a blocked first step. Record native evidence separately. Require `verifyRelease` for release.
- [ ] Follow [every increment](../../ROADMAP.md#every-increment). Syntax and types stay unchanged, so run parser, diagnostics and editor regressions. Update affected examples, API docs, inventory and both compliance tables with evidence. Run `./gradlew verifyAll` before merge and record revision, outcomes, skips and limitations in [verification](verification.md). Update the dashboard, roadmap and changelog only on verified completion.
