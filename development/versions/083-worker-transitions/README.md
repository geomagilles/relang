# 083 — Commit one event and its outgoing commands atomically

[Roadmap](../../ROADMAP.md#worker-and-messaging) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation) · [§3.5](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#35-execution-lifecycle-and-host-operations)

**Requires** 077, 079, 080, 081, 082

**Inventory** [STEP, HOST, SAVE](../../LANGUAGE.md)

## Scope

Connect all four transports to the database worker. Serialize transitions per execution. Persist the consumed event, Core result and ordered intents together. Relay committed intents with stable IDs.

## Acceptance

Replay the queued conformance case. Crash before commit, after commit before acknowledgment and after publish before marking sent. Recover one logical transition and deduplicate downstream delivery across all four configurations.

## Lemline reuse

Adapt Lemline AbstractOutbox, WithOutboxRepository, cleanup and subscriber logic. Replace workflow-specific codecs with the agreed envelopes.

Apply the [shared worker constraints](../../ROADMAP.md#worker-and-messaging) to this increment.
