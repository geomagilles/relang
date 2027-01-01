# 081 — Deliver events and commands through Kafka

- [x] Turn the [acceptance case](README.md#acceptance) into a failing test. Record the baseline and affected consumers.
- [x] Assess Lemline SmallRye configuration, NamespaceDeadLetterQueue, WorkflowConsumerKafkaTest and producer shutdown tests. Keep Kafka offsets outside workflow identity.
- [x] Provide Kafka delivery with execution keys, consumer groups, confirmed sends and restartable subscriptions. Use PostgreSQL for worker state in integration tests.
- [x] Test lost publish confirmations, partition reassignment, bounded polling and poison records. Commit contiguous offsets only after durable handoff. Test independent execution progress.
- [x] Compare uninterrupted and fresh-process recovery. Update current examples, host documentation and fixtures. Follow the [RFC policy](../../decisions/README.md) before changing persistence or compatibility.
- [x] Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done). Record commands, results, exclusions and backend versions in [verification](verification.md).
- [x] Run `./gradlew :relang-worker:test verifyExecutionGraph`, `verifyFast` and `verifyAll`. Defer combined native checks to 088.
