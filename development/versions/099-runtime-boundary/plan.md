# 099 — Extract the shared execution loop

- [ ] Turn the [acceptance case](README.md#acceptance) into a failing test. Compare the linked Lemline implementation with current worker behavior.
- [ ] Define module dependencies under decisions [008](../../decisions/008-unified-execution.md) and [009](../../decisions/009-native-runner.md). Test that Core has no JDBC, broker or runner dependency and the embedded host loads without broker clients.
- [ ] Map Lemline ACTION batching to ReLang run-to-suspension semantics. Keep one explicit event per Core call. Inventory each SQL access by purpose before changing it.
- [ ] Compare uninterrupted and fresh-process traces for the same event order. Check recovery, rejection and ownership at each affected handoff.
- [ ] Update affected examples, fixtures, help and Writerside references. Follow the [RFC procedure](../../decisions/README.md#snapshot-and-runtime-compatibility-rfcs) before persistence or compatibility changes.
- [ ] Run focused tests, `verifyFast` and `verifyAll`. Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done), including applicable native checks under the delivery timing rules. Explain exclusions and record [results](verification.md).
