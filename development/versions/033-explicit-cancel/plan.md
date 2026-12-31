# 033 — Explicit cancellation and owner closure

- [x] Start from [DurableWorkerTest](../../../relang-runner/src/test/java/com/relang/nodes/DurableWorkerTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [x] Persist withdrawals and requested, parent, owner or compensation reasons when applicable. Restart after close, reconcile late evidence without reopening code, and race dispatch with cancellation.
- [x] Drive a committed receive and an uncommitted receive independently. Cancel both before the next match. Restart at the withdrawal commit. A buffered message must remain available. Track the interim automatic reason from 026 separately from explicit cancellation.
- [x] Compare successful closure with a canceled or failed owner with an action pending in the outbox. Preserve execution evidence and the exact operation ID even after an uncertain send outlives a successful owner. Recheck captured policies in 037–038, spawns in 042 and caps in 048.
- [x] Split the 011 trace. When B is still unsent, withdraw it and assert ActionCanceled and zero sends. When B has already been sent and its success is queued, a cancellation request cannot erase the success. Deliver it once after restart. Test both hosts. Test managed receives here and repeat with external receive events at 041.
- [x] Extend the 012 terminal path in ReferenceRunner, WorkflowRunner and DurableWorker to explicit task cancellation. On the same commit as Completed retain a discarded notification. Crash before first send and prove eligible delivery under the same ID with zero parent steps. Crash after send and keep uncertain evidence. Extend the 012 CheckReference test with explicit cancellation and expired work before moving archived workflows to this build.
- [x] Run `./gradlew :relang-runner:test --tests '*.DurableWorkerTest'` and the new focused tests.
- [x] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).

The [combined native checks](../036-positional-await/verification.md#combined-native-qualification) passed after 036 merged.

## Language Guide coverage

- [Canceling work](../../../relang-docs/topics/reference-cancellation.md) covers single, list, duplicate, optional and resolved targets. The invalid list shows the diagnostic.
- [Keeping the next signal](../../../relang-docs/topics/reference-cancellation.md#keeping-the-next-signal) covers saved and fresh receives in the JVM worker.
- [Checking an external action](../../../relang-docs/topics/reference-cancellation.md#checking-an-external-action) and [owner closure](../../../relang-docs/topics/reference-cancellation.md#when-the-execution-ends) distinguish withdrawal, pending work and late evidence.
- [Step control](../../../relang-docs/topics/reference-step.md#withdrawing-a-command) and [recovery](../../../relang-docs/topics/reference-state-format.md#cancellation-history) cover the host proof and the persisted reason.
