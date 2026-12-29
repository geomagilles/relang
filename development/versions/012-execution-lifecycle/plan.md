# 012 — Execution identity and host lifecycle

- [x] Start from [DurableWorkerTest](../../../relang-runner/src/test/java/com/relang/nodes/DurableWorkerTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [x] Test manual resume with uncleared blockers, cancellation and competing wait or reconciliation events. Exercise concrete resource and policy reasons in 013 and 037.
- [x] Expose start, describe, resume and cancel. Show committed decisions separately from outstanding work, cancellation and cause or panic references. Redact raw payloads. Serialize terminal writes across restart.
- [x] Extend the native and standalone event driver from 011 for lifecycle operations. Run each resumed program in a fresh process, supply one event, and assert each command, checkpoint, outcome and diagnostic at that boundary. A JVM worker finishing a native suspension is a separate interoperability test.
- [x] Extend DocumentationTest to supply entry arguments, deterministic events and expected traces. Count executed examples and fail on an omitted affected module. Reuse this driver for payment, approval and capped batches.
- [x] At the first Completed transition retain eligible committed external work independently of the closed continuation. Drive the surviving outbox after restart. On accepted owner cancellation atomically fence further sends. Repeat for panic in 013 and root failure in 026.
- [x] Recheck the 011 inventory and CheckReference late-delivery and failed-owner cases. Exercise an unacknowledged A and an unsent B separately. Keep the pre-release scope for current builds.
- [x] Apply 008 entry validation on each start before allocating runnable work. Refuse unproven signatures, malformed values and hidden handles even in inactive alternatives. Repeat after expanding validated transfer types in 025.
- [x] In the CheckReference late-reply case complete A before acknowledging publication of A, then restart after successful closure. Never resend resolved A. Publish the still-unsent eligible B exactly once in this schedule. No additional workflow step. Repeat with withdrawal in 033, captured attempts in 037 and uncertain sends in 038.
- [x] Run `./gradlew :relang-core:test --tests '*.DurableWorkerTest'` and the new focused tests.
- [x] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).

## Implementation and evidence

- [RFC 006](../../decisions/006-execution-lifecycle.md) governs both saved formats.
  WorkerLifecycleTest covers blocked roots, late replies, release, cancellation
  and identity with each worker codec. DurableWorkerTest covers races between
  dispatch admission, suspension, policy repair and a competing verdict.
- StepProgramTest and CheckReference exercise deferred admission, cancellation,
  state size, privacy, restart and delivery. EventScenario adds the same lifecycle
  to every one-event launcher. The [identity fixture](../../../conformance/events/identity)
  checks a wait across fresh processes.
- ExecutionSelfTest, [execution-self](../../../conformance/durability/execution-self)
  and [self-field](../../../conformance/diagnostics/self-field) cover resolution,
  source spans and recovery. Verify editor behavior with the shared self.re example.
  Run both step traces in DocumentationTest and the state format topic in Writerside.
