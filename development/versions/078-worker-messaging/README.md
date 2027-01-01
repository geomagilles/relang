# 078 — Define transport contracts and shared delivery tests

[Roadmap](../../ROADMAP.md#worker-and-messaging) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation)

**Requires** 076, 077

**Inventory** [HOST, STEP](../../LANGUAGE.md)

## Scope

Define event and command envelopes, delivery identity, durable acceptance, redelivery, publication confirmation and shutdown. Ship a deterministic test transport and reusable adapter suite.

## Acceptance

Send A twice and B once, reorder transport deliveries and lose an acknowledgment. Preserve IDs and payloads across retries. A stale consumer cannot acknowledge another delivery. Distinguish transport duplicates from two legitimate events.

## Lemline reuse

Compare Lemline MessageHandler, MessageSubscriber, emitter and namespace APIs. Keep broker metadata separate from Core payloads and operation identity.

Apply the [shared worker constraints](../../ROADMAP.md#worker-and-messaging) to this increment.
