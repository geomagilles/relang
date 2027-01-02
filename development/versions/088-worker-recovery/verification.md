# 088 — Verification

Focused matrix passed on 2027-01-02. Aggregate verification is in progress.

## Recovery matrix

Ran `./gradlew :relang-worker:test --tests '*WorkerRecoveryTest' --tests '*WorkerCompetitionTest' --tests '*WorkerMapRecoveryTest' verifyExecutionGraph`.
The [fixture matrix](../../../relang-worker/README.md#reproducing-worker-recovery)
lists the image tags and JDBC, Kafka and AMQP client versions.
Image identities from `docker image inspect` on this host follow.

| Queue and database | Parent and receipts | Publisher competition | Fourth map reply | Image SHA-256 |
| --- | --- | --- | --- | --- |
| SQLite JDBC 3.54.1.0 | Pass | Pass | Pass | Local file |
| PGMQ 1.8.1 on PostgreSQL 17.7 | Pass | Pass | Pass | `f38e323c4817b5aa4116eb74b102279211cd344d81335d5fdfe3d4f0c8034a99` |
| Kafka 4.1.1 with PostgreSQL 17.10 | Pass | Pass | Pass | `0bc1bb2478f45b6cea78864df86acdc11e8df2c5172477819a4d12942cbe5d40` |
| RabbitMQ 4.2.3 with PostgreSQL 17.10 | Pass | Pass | Pass | `e831b3cdc1e6a3abd86bb67a75a54b319f5a2fc4dc3adf68e73417bbd266ef8b` |

Both external brokers used PostgreSQL image
`2203e6282d9e7de7c24d7da234e2a744fb325df366a3fd8ed940e8abbee39527`.
Single-node tests use deterministic clocks, a provider fixture and injected
publication errors. Cluster failover, retention beyond an outage and live
HTTP services are outside these results.
