# RFC 029 — Worker delivery envelope

Accepted 2027-01-01 for [078](../versions/078-worker-messaging/README.md).
Apply [v0.1 §§9.1–9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries)
and the [snapshot policy](../../specs/v0.1/contracts/05-snapshot-rfc-policy.md).
The transport carries immutable opaque bytes. No change to Core formats.

Use magic RLM1 (four ASCII bytes), one byte for EVENT (1) or COMMAND (2),
then execution ID, stable message ID, operation ID and payload. Prefix
each field with its signed 32-bit big-endian byte length. Text is strict
UTF-8 under RFC 028 identity rules. Empty operation ID means no correlated
operation. Bound the complete frame at 64 MiB. Reject unknown versions,
kinds, malformed lengths and trailing bytes. Preserve malformed deliveries
in a durable quarantine before acknowledging. Isolate deployments and
channels with separate destinations. Key each execution independently.
Opaque event bytes keep broker offsets and lease tokens out of Core.

A confirmed publish can still be duplicated. Acknowledge a delivery
only after durable acceptance or quarantine. Losing confirmation or
acknowledgment can repeat the same bytes. Each transport fences stale
attempts. Do not equate transport order with durable acceptance order.
A transport retry cannot authorize another provider attempt.

Drain before changing the envelope version or restore matching software,
queues and storage together. Never silently reinterpret old messages.

## Host boundary and tests

Lemline MessageSubscriber provides demand and shutdown control. Transport
uses a bounded poll and explicit close for the same responsibilities.
Replace MessageHandler acknowledgment with Sink return after durable
retention. Replace framework emitters with a confirmed publish. Namespace
destinations remain transport configuration. Use separate queues for
events and commands. No workflow models or connector code imported.

EnvelopeTest checks exact bytes, adjacent versions, malformed text,
truncation and the full frame bound. HandoffTest interrupts a fresh
JVM after SQLite admission before acknowledgment and replays the
frame in another process. See the [077 schema](028-worker-storage.md)
and [verification](../versions/078-worker-messaging/verification.md).
Contracts 08 and 10 and compiled tags remain unchanged.
