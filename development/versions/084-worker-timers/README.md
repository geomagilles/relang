# 084 — Schedule durable timers and deadlines

[Roadmap](../../ROADMAP.md#worker-and-messaging) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§6.5](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#65-timers-and-deadlines) · [§9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation) · [§9.3](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#93-policy-visibility)

**Requires** 083, 040

**Inventory** [WORK, STEP, SAVE](../../LANGUAGE.md)

## Scope

Persist due times and emit explicit timer events. Keep scheduling outside Core and use its existing resolution rules.

## Acceptance

Stop before a timer is due, reopen after its due time and inspect the unchanged checkpoint. Deliver TimerFired twice and observe one resolution. A canceled timer cannot wake the execution.

## Lemline reuse

Adapt WaitRepository and AbstractScheduledTask from Lemline. Compare clock precision, claim expiry and restart behavior with TimerScenario.

Apply the [shared worker constraints](../../ROADMAP.md#worker-and-messaging) to this increment.
