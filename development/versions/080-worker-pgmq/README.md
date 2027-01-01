# 080 — Deliver through PostgreSQL and PGMQ

[Roadmap](../../ROADMAP.md#worker-and-messaging) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation)

**Requires** 077, 078

**Inventory** [HOST, SAVE](../../LANGUAGE.md)

## Scope

Add PGMQ delivery using PostgreSQL persistence. Verify that enqueue joins the state transaction or route through a durable outbox.

## Acceptance

Run the adapter suite on PostgreSQL with PGMQ. Race consumers, expire visibility and reject a stale settlement. Roll back a transition and verify no message becomes deliverable.

## Lemline reuse

Reuse PgmqClient polling, visibility extension, batch handling and connector tests where compatible. Check whether pooled calls can participate in the caller transaction.

Apply the [shared worker constraints](../../ROADMAP.md#worker-and-messaging) to this increment.
