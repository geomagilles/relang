# 089 — Register durable local executions in SQLite

- [ ] Reproduce the [acceptance case](README.md#acceptance) as a failing process test and record the affected hosts.
- [ ] Review the local store RFC before writing a format. Resolve one-module worker binding, local directory discovery, private file permissions and atomic recovery across the catalog and worker state. Keep user IDs out of paths and reserve child IDs.
- [ ] Flush the committed ID to stderr before the first effect. Handle a failed write without dispatch. Test empty, oversized and reserved IDs, two programs in one store, malformed input, a read-only directory and a full disk.
- [ ] Crash at registration and verify that each visible ID has exactly one recoverable start across multiple programs.
- [ ] Use DatabaseConfig and the shared migration lock for catalog creation. Inject a rollback between catalog insert and start publication on the borrowed connection. Verify neither survives.
- [ ] Compare uninterrupted execution with fresh-process recovery. Record the event order, stored revisions, effect counts and refusal paths. Verify that observation alone makes no progress.
- [ ] Update affected examples, fixtures, help and Writerside references. Follow the [RFC procedure](../../decisions/README.md#snapshot-and-runtime-compatibility-rfcs) before persistence or compatibility changes.
- [ ] Run focused tests, `verifyFast` and `verifyAll`. Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done), including applicable native checks under the delivery timing rules. Explain exclusions and record [results](verification.md).
