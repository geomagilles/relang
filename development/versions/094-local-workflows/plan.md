# 094 — Recover child executions and external waits locally

- [ ] Reproduce the [acceptance case](README.md#acceptance) as a failing process test and record the affected hosts.
- [ ] Use shared child and signal handlers. Distinguish external input required from a future local deadline. Document the event handoff and exit status, including how to continue a waiting ID without inventing approval.
- [ ] Test isolation between roots, duplicate signals, mismatched types, child deadlines, partial collections and closure with surviving work. Show how that work drains after interruption without running the closed continuation again.
- [ ] Interleave two roots and verify that join recovery, limit release and signal delivery stay within the intended tree.
- [ ] Run the adapted repository race tests under two local roots. Check that a child can wake its parent without opening another root’s subscription.
- [ ] Compare uninterrupted execution with fresh-process recovery. Record the event order, stored revisions, effect counts and refusal paths. Verify that observation alone makes no progress.
- [ ] Update affected examples, fixtures, help and Writerside references. Follow the [RFC procedure](../../decisions/README.md#snapshot-and-runtime-compatibility-rfcs) before persistence or compatibility changes.
- [ ] Run focused tests, `verifyFast` and `verifyAll`. Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done), including applicable native checks under the delivery timing rules. Explain exclusions and record [results](verification.md).
