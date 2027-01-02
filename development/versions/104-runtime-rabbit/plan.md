# 104 — Reuse Lemline’s SmallRye RabbitMQ integration for confirmed delivery

- [ ] Turn the [acceptance case](README.md#acceptance) into a failing test. Record upstream paths, adaptations, notices and test provenance under the [extraction plan](../099-runtime-boundary/extraction.md).
- [ ] Review RFC [033](../../decisions/033-rabbit-delivery.md). Test queue durability, retry limits, poison isolation and redelivery. A publisher confirm alone cannot atomically settle the incoming message.
- [ ] Prove duplicate suppression and predecessor fencing or retain the minimum transactional PostgreSQL inbox and outbox evidence required. Count this cost separately and make no unsupported zero-SQL claim.
- [ ] Adapt topology and shutdown tests. Verify publication failure on missing routing, connection loss before confirmation and restart with a pending relay record.
- [ ] Compare uninterrupted and fresh-process traces for the same event order. Check recovery, rejection and ownership at each affected handoff.
- [ ] Update affected examples, fixtures, help and Writerside references. Follow the [RFC procedure](../../decisions/README.md#snapshot-and-runtime-compatibility-rfcs) before persistence or compatibility changes.
- [ ] Run focused tests, `verifyFast` and `verifyAll`. Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done), including applicable native checks under the delivery timing rules. Explain exclusions and record [results](verification.md).
