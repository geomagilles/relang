# 043 — Competing child deadlines and cancellation

- [x] Start from [DurableWorkerTest](../../../relang-runner/src/test/java/com/relang/nodes/DurableWorkerTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [x] Repair the setting and resume. Verify exactly one child and an unchanged previously committed deadline.
- [x] Compare a deadline exactly at the upper bound with one millisecond beyond it. Crash and recover during policy suspension. Assert no child creation, timeout resolution or cancellation for the rejected spawn.
- [x] Persist one parent-handle resolution and independent child terminal evidence. Test deadline recovery and stale completion after owner closure.
- [x] Crash after the deadline commit but before sending cancellation. Observe a late child panic independently. The parent keeps its timeout. Repeat with cancellation winning before creation and verify no stale creator can start work.
- [x] Run `./gradlew :relang-runner:test --tests '*.DurableWorkerTest'` and the new focused tests.
- [x] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
- [x] Verify native behavior in 044.
