# 090 — Resume by ID with exclusive execution ownership

- [ ] Reproduce the [acceptance case](README.md#acceptance) as a failing process test and record the affected hosts.
- [ ] Exercise an explicit correlated reply on resume before automatic scheduling is available. Preserve the command identity and refuse stale or mismatched input.
- [ ] Specify ownership acquisition, crash release and stale writer fencing. Never hold a SQLite transaction across waits or provider calls. Ensure two unrelated IDs can make progress independently.
- [ ] Reject unknown IDs, damaged state, unsupported schema, changed build, binding or code digest before guest evaluation. Repeat terminal resume and reproduce the saved result, cancellation or panic without reopening the root.
- [ ] Fence stale owners across process loss. Verify that resuming one ID cannot claim messages from another root.
- [ ] Filter claims by root before delivery. Race recovery against lease expiry and reject a late acknowledgement from the previous subscriber.
- [ ] Compare uninterrupted execution with fresh-process recovery. Record the event order, stored revisions, effect counts and refusal paths. Verify that observation alone makes no progress.
- [ ] Update affected examples, fixtures, help and Writerside references. Follow the [RFC procedure](../../decisions/README.md#snapshot-and-runtime-compatibility-rfcs) before persistence or compatibility changes.
- [ ] Run focused tests, `verifyFast` and `verifyAll`. Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done), including applicable native checks under the delivery timing rules. Explain exclusions and record [results](verification.md).
