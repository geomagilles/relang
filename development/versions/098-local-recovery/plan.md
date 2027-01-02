# 098 — Qualify durable local execution across crashes

- [ ] Reproduce the [acceptance case](README.md#acceptance) as a failing process test and record the affected hosts.
- [ ] Assert stable command identities, provider evidence, no lost acknowledged input and one terminal result per root. Include fourth-item map replay, multiple dispatch groups, disabled providers, stale ownership and corrupted storage.
- [ ] Test clean and incremental archives. Record the JVM, native interpreter and worker runs separately, include executable examples and update the release checklist. Preserve unrelated native execution holds.
- [ ] Compare the shared SQLite traces and operation counts. Account separately for local catalog and observation costs.
- [ ] Compare component versions, connector identities and adapted Lemline failure fixtures on both hosts. Fail a run that falls back to an independent queue or database implementation.
- [ ] Compare uninterrupted execution with fresh-process recovery. Record the event order, stored revisions, effect counts and refusal paths. Verify that observation alone makes no progress.
- [ ] Update affected examples, fixtures, help and Writerside references. Follow the [RFC procedure](../../decisions/README.md#snapshot-and-runtime-compatibility-rfcs) before persistence or compatibility changes.
- [ ] Run focused tests, `verifyFast` and `verifyAll`. Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done), including applicable native checks under the delivery timing rules. Explain exclusions and record [results](verification.md).
