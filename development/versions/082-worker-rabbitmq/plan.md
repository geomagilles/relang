# 082 — Deliver events and commands through RabbitMQ

- [x] Turn the [acceptance case](README.md#acceptance) into a failing test. Record the baseline and affected consumers.
- [x] Assess RabbitTopologyBootstrap, RabbitConnectorShutdown and WorkflowConsumerRabbitMQTest. Reuse routing and topology validation where applicable.
- [x] Provide RabbitMQ delivery with durable topology, persistent messages, publisher confirms and manual acknowledgment. Use PostgreSQL for worker state in integration tests.
- [x] Exercise mandatory routing, lost confirms, bounded prefetch, reconnect and dead lettering. Prevent repeated rejection from creating an unbounded immediate retry loop.
- [x] Compare uninterrupted and fresh-process recovery. Update current examples, host documentation and fixtures. Follow the [RFC policy](../../decisions/README.md) before changing persistence or compatibility.
- [x] Apply [Every increment](../../ROADMAP.md#every-increment) and the [Definition of Done](../../../AGENTS.md#definition-of-done). Record commands, results, exclusions and backend versions in [verification](verification.md).
- [x] Run `./gradlew :relang-worker:test verifyExecutionGraph`, `verifyFast` and `verifyAll`. Defer combined native checks to 088.
