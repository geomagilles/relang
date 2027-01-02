# 093 — Run configured actions and reconcile uncertain attempts

- [ ] Reproduce the [acceptance case](README.md#acceptance) as a failing process test and record the affected hosts.
- [ ] Configure the shared provider registry. Validate bindings before sending. Keep credentials outside snapshots. A missing provider gives a recoverable diagnostic. Unknown outcomes require reconciliation or proof of no effect before retry.
- [ ] Exercise timeout versus success, lost reservation acknowledgment, duplicate completion, exhausted attempts, dispatch limits and late replies after closure. Compare provider calls with committed intent and receipt counts.
- [ ] Compare the attempt and reconciliation trace with the distributed worker. Check that ordinary calls need no separate action consumer.
- [ ] Run the shared provider fixtures with local configuration. Check credentials stay outside messages and redelivery cannot bypass reconciliation.
- [ ] Compare uninterrupted execution with fresh-process recovery. Record the event order, stored revisions, effect counts and refusal paths. Verify that observation alone makes no progress.
- [ ] Update affected examples, fixtures, help and Writerside references. Follow the [RFC procedure](../../decisions/README.md#snapshot-and-runtime-compatibility-rfcs) before persistence or compatibility changes.
- [ ] Run focused tests, `verifyFast` and `verifyAll`. Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done), including applicable native checks under the delivery timing rules. Explain exclusions and record [results](verification.md).
