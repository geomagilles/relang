# 012 — Execution identity and host lifecycle

- [ ] Start from [DurableWorkerTest](../../../relang-core/src/test/java/com/relang/nodes/DurableWorkerTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Expose start, describe, resume and cancel. Show committed decisions separately from outstanding work, cancellation and cause or panic references. Redact raw payloads. Serialize terminal writes across restart.
- [ ] Extend the native and standalone event driver from 011 for lifecycle operations. Run each resumed program in a fresh process, supply one event, and assert each command, checkpoint, outcome and diagnostic at that boundary. A JVM worker finishing a native suspension is a separate interoperability test.
- [ ] Extend DocumentationTest to supply entry arguments, deterministic events and expected traces. Count executed examples and fail on an omitted affected module. Reuse this driver for payment, approval and capped batches.
- [ ] At the first Completed transition retain eligible committed external work independently of the closed continuation. Drive the surviving outbox after restart. On accepted owner cancellation atomically fence further sends. Repeat for panic in 013 and root failure in 026.
- [ ] Before changing delivery, inventory discarded notifications and update the previous stop-on-close assertion in CheckReference. Test a top-level 000 failure with unsent work now. For owners relying on suppression, require explicit removal of the enqueue or keep the program on its archived build until 033 provides task withdrawal. Never silently enable a previously suppressed send.
- [ ] Run `./gradlew :relang-core:test --tests '*.DurableWorkerTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
