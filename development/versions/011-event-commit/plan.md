# 011 — Commit one event and its whole command batch

- [x] Start from [GoldenRecoveryTest](../../../relang-runner/src/test/java/com/relang/nodes/GoldenRecoveryTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [x] Align DurableWorker and StepProgram with the ReferenceRunner outbox. Compare event order, typed slots, aliases, ordinals and effects after every injected restart.
- [x] For existing managed receives, separate accepting an input from matching it. Creating a receive must not consume a buffered signal. Commit registration before delivery and resume between matches. Use a typed local queue fixture here. Reserve stable external acknowledgements and ingress checks for 041.
- [x] Retire observable intermediate commits around creation, status reads and resolution. A wakes the caller, which queues C and suspends again before queued B. Crash before commit and retry A ahead of B with zero published C commands. Crash after commit and restore one C and the new continuation without reapplying A.
- [x] Drive separate queued timer firings one at a time. Distinguish those from multiple graph decisions caused by one shared event. Preserve durable inbox order and a fenced writer across process replacement.
- [x] Keep the operation table and already created intents on a terminal step. Distinguish an immutable result from driver work remaining in the same commit. Check closed-state evidence survives restart before the lifecycle API is introduced.
- [x] Replace the fixed runner schedule with a shared scenario adapter. Enumerate applicable event fixtures, assert the exact ordered requests, responses, sends, provider effects and consumed events, and fail if any applicable case is undiscovered or skipped. Expand GoldenRecoveryTest beyond its single program, under both worker codecs.
- [x] Supply the minimal one-event driver for the native interpreter and compiled program here. Start each in a fresh process, submit one reply and compare command IDs, states and results directly with the JVM trace. Extend this driver for lifecycle operations in 012.
- [x] Record publication, pending acknowledgement, eligibility and resolution per operation ID. Distinguish ReferenceRunner recomputing a deterministic value from sending a real command. Fence stale writers. Recheck eligibility before each invocation, even after closure.
- [x] Migrate simultaneousTimersPreferSourcePositionOverCreationOrder. Replace bulk fireDue processing, including invalidation and request deadlines. At equal UTC readings enqueue B before A, then reverse. Commit one firing and the resulting step, restart, and keep the first recorded winner. Use one shared leaf deciding two branches as the source-position control. Replay externally in 040.
- [x] Represent events/queued as one expected trace with equivalent typed local echo fixtures. Bind the managed request and step dispatch separately to the same Int contract from 005. Do not execute step-only source in the worker. Compare both reply orders and the 705 result. Project success or handle failure explicitly before arithmetic, including after 027–028.
- [x] Run `./gradlew :relang-core:test --tests '*.GoldenRecoveryTest'` and the new focused tests.
- [x] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).

In 033 contrast the already queued B reply with a separate run where B has never been sent.
The [RFC](../../decisions/005-event-commit.md) governs transaction boundaries and saved records.
