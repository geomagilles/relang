# 092 — Drive local timers and deadlines automatically

- [ ] Reproduce the [acceptance case](README.md#acceptance) as a failing process test and record the affected hosts.
- [ ] Use the shared scheduler and committed clock. Scope scans to the selected execution tree. Sleep until due or wake for input or cancellation without busy polling or holding a writer lock.
- [ ] Inject clock jumps, zero and tied deadlines, overflow, duplicate scans, withdrawal and crashes before and after enqueue and consumption. Prove an overdue timer for another root remains untouched.
- [ ] Test restart on either side of the transfer from a parked wait to a ready SQLite message.
- [ ] Wake a stopped subscription at the committed deadline. Race the scheduler with shutdown and check that redelivery preserves the timer identity.
- [ ] Compare uninterrupted execution with fresh-process recovery. Record the event order, stored revisions, effect counts and refusal paths. Verify that observation alone makes no progress.
- [ ] Update affected examples, fixtures, help and Writerside references. Follow the [RFC procedure](../../decisions/README.md#snapshot-and-runtime-compatibility-rfcs) before persistence or compatibility changes.
- [ ] Run focused tests, `verifyFast` and `verifyAll`. Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done), including applicable native checks under the delivery timing rules. Explain exclusions and record [results](verification.md).
