# RFC 033 — RabbitMQ delivery

Accepted 2027-01-01 for [082](../versions/082-worker-rabbitmq/README.md).
Apply [v0.1 §§9.1–9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries)
and the [snapshot policy](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md).

Provision dedicated durable quorum queues named Q and Q.dead for each
destination. Restrict Q to ASCII letters, digits, underscore and hyphen
(1–200 characters). Disable automatic discard on repeated delivery by
setting x-delivery-limit to -1. Require capacity for RFC 029 frames.
Use the default exchange, exact queue routing, persistent bodies and
mandatory publisher confirms. Keep the intent pending on basic.return,
nack, timeout or channel loss. A broker confirmation and database
commit are separate. Resend uncertain publications with identical IDs.

Subscribe only on the first poll. Use bounded prefetch and individual acknowledgments. Never recover
delivery tags across connections. Close and recreate failed transports.
Reject outbound frames above 64 MiB. Configure max_message_size to
67108864. Start explicit retries at 250 ms. Double each delay up to
16 seconds, for 111.75 seconds total. Republish with a transport-only
integer header relang-retries incremented from zero. On the twelfth
rejection publish to Q.dead. Confirm routing before acknowledging
the original. Crashes can duplicate a copy or repeat a retry. Retain
and inspect dead letters separately from durable Handoff quarantine.
Replay unchanged bytes via publish to reset the retry count. Acknowledge
the dead copy after confirmation.

Adapt Lemline RabbitTopologyBootstrap and RabbitConnectorShutdown
to direct destinations and explicit client lifecycle. Keep namespace
selection in deployment configuration. Exercise WorkflowConsumerRabbitMQTest
scenarios in RabbitTransportTest including disconnect after PostgreSQL
admission, redelivery, poison frames, mandatory routing and shutdown.
Drain or restore matching topology and storage together. RFC 029
version rejection applies unchanged. No new Core format.
