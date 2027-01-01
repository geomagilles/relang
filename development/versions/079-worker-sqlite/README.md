# 079 — Run embedded queues on SQLite

[Roadmap](../../ROADMAP.md#worker-and-messaging) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation)

**Requires** 077, 078

**Inventory** [HOST, SAVE](../../LANGUAGE.md)

## Scope

Provide local durable delivery without a broker. Use the same SQLite transaction for state and queue writes when sharing a database.

## Acceptance

Run the adapter suite on a real file. Kill a consumer between claim and acknowledgment, reopen the file, reclaim after expiry and reject the stale acknowledgment.

## Lemline reuse

Start from Lemline SqliteQueue, SqliteDatabase, migration resources and connector settlement tests. Check transaction ownership before sharing a connection.

Apply the [shared worker constraints](../../ROADMAP.md#worker-and-messaging) to this increment.
