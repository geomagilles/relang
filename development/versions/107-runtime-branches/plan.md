# 107 — Reuse Lemline fork repositories for distributed joins and limits

- [ ] Turn the [acceptance case](README.md#acceptance) into a failing test. Record upstream paths, adaptations, notices and test provenance under the [extraction plan](../099-runtime-boundary/extraction.md).
- [ ] Apply RFC [039](../../decisions/039-dispatch-limits.md) to concurrent replies and cancellation. Serialize slot release and refill, direct winner identities, failures and withdrawals. Preserve finite surviving work after closure.
- [ ] Compare local and multi-worker execution for the same accepted order. Avoid distributed fork records for an ordinary sequential chain. Check duplicate branch creation, partial publish and cleanup.
- [ ] Port repository concurrency tests. Force a partial send followed by replay. Assert one durable branch identity, a single join and correct slot accounting for each admitted branch.
- [ ] Compare uninterrupted and fresh-process traces for the same event order. Check recovery, rejection and ownership at each affected handoff.
- [ ] Update affected examples, fixtures, help and Writerside references. Follow the [RFC procedure](../../decisions/README.md#snapshot-and-runtime-compatibility-rfcs) before persistence or compatibility changes.
- [ ] Run focused tests, `verifyFast` and `verifyAll`. Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done), including applicable native checks under the delivery timing rules. Explain exclusions and record [results](verification.md).
