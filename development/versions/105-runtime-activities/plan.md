# 105 — Reuse Lemline activity execution in the consuming worker

- [ ] Turn the [acceptance case](README.md#acceptance) into a failing test. Record upstream paths, adaptations, notices and test provenance under the [extraction plan](../099-runtime-boundary/extraction.md).
- [ ] Review RFC [022](../../decisions/022-reconciliation.md) and [036](../../decisions/036-worker-actions.md). Commit the intent and reserve the attempt before I/O, outside any open database transaction during the call. Require stable keys, stale sender fencing and durable receipts for uncertain effects.
- [ ] Test missing providers, failures, duplicate completion, immediate retry, exhausted budgets and unknown outcomes. Document which pure or idempotent handlers can safely avoid extra storage. Never infer retry authority from redelivery.
- [ ] Port HTTP fixtures against a controlled endpoint. Test redirect policy, cancellation and response loss. Confirm no provider I/O runs on a messaging event loop or inside a database transaction.
- [ ] Compare uninterrupted and fresh-process traces for the same event order. Check recovery, rejection and ownership at each affected handoff.
- [ ] Update affected examples, fixtures, help and Writerside references. Follow the [RFC procedure](../../decisions/README.md#snapshot-and-runtime-compatibility-rfcs) before persistence or compatibility changes.
- [ ] Run focused tests, `verifyFast` and `verifyAll`. Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done), including applicable native checks under the delivery timing rules. Explain exclusions and record [results](verification.md).
