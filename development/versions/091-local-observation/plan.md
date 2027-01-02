# 091 — List and inspect local executions without advancing them

- [ ] Reproduce the [acceptance case](README.md#acceptance) as a failing process test and record the affected hosts.
- [ ] Use a collision-free command grammar for IDs and paths. Keep generated IDs available via list even when the process lost stdout and stderr.
- [ ] Report code version, revision, blockers, command and operation IDs, timer deadlines, child links, dispatch slots, cancellation requests and uncertain attempts. Redact arguments, secrets and provider payloads by default.
- [ ] Exercise active readers during commit, missing stores without creation, damaged records and unknown IDs. Verify trace and generated ID on stderr leave program output intact. Keep file-based inspection separate.
- [ ] Use a consistent read across the catalog, queue and parked records. Prove that observation cannot claim or acknowledge a message.
- [ ] Trace database and connector lifecycle calls. Assert zero migrations, subscriptions, acknowledgements and writes during list and inspect, including on an absent store.
- [ ] Compare uninterrupted execution with fresh-process recovery. Record the event order, stored revisions, effect counts and refusal paths. Verify that observation alone makes no progress.
- [ ] Update affected examples, fixtures, help and Writerside references. Follow the [RFC procedure](../../decisions/README.md#snapshot-and-runtime-compatibility-rfcs) before persistence or compatibility changes.
- [ ] Run focused tests, `verifyFast` and `verifyAll`. Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done), including applicable native checks under the delivery timing rules. Explain exclusions and record [results](verification.md).
