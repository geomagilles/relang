# 104 — Recover RabbitMQ deliveries across lost confirmations

- [ ] Turn the [acceptance case](README.md#acceptance) into a failing test. Compare the linked Lemline implementation with current worker behavior.
- [ ] Review RFC [033](../../decisions/033-rabbit-delivery.md). Test queue durability, retry limits, poison isolation and redelivery. A publisher confirm alone cannot atomically settle the incoming message.
- [ ] Prove duplicate suppression and predecessor fencing or retain the minimum transactional PostgreSQL inbox and outbox evidence required. Count this cost separately and make no unsupported zero-SQL claim.
- [ ] Compare uninterrupted and fresh-process traces for the same event order. Check recovery, rejection and ownership at each affected handoff.
- [ ] Update affected examples, fixtures, help and Writerside references. Follow the [RFC procedure](../../decisions/README.md#snapshot-and-runtime-compatibility-rfcs) before persistence or compatibility changes.
- [ ] Run focused tests, `verifyFast` and `verifyAll`. Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done), including applicable native checks under the delivery timing rules. Explain exclusions and record [results](verification.md).
