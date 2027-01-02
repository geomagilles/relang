# 095 — Cancel a running or interrupted execution by ID

- [ ] Reproduce the [acceptance case](README.md#acceptance) as a failing process test and record the affected hosts.
- [ ] Specify root cancellation as an explicit host control under the lifecycle contract. Distinguish it from guest handle cancellation under §6.7.
- [ ] Order cancellation against Start, timer expiry, matching, dispatch admission and completion. Withdraw eligible unsent work, notify children and reconcile already attempted effects. Never claim that cancellation reversed a provider effect.
- [ ] Exercise repeated requests, blocked execution, unknown IDs, completion winning a race and terminal result preservation. Keep Ctrl+C and abrupt process death recoverable without implicit cancellation.
- [ ] Race cancellation against a claimed continuation and a parked wakeup. Verify stale delivery cannot restart cancelled work.
- [ ] Submit from a second process while the owner is offline. Verify persistence without starting the target and replay through the same cancellation handler on resume.
- [ ] Compare uninterrupted execution with fresh-process recovery. Record the event order, stored revisions, effect counts and refusal paths. Verify that observation alone makes no progress.
- [ ] Update affected examples, fixtures, help and Writerside references. Follow the [RFC procedure](../../decisions/README.md#snapshot-and-runtime-compatibility-rfcs) before persistence or compatibility changes.
- [ ] Run focused tests, `verifyFast` and `verifyAll`. Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done), including applicable native checks under the delivery timing rules. Explain exclusions and record [results](verification.md).
