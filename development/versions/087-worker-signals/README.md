# 087 — Deliver typed signals through a durable inbox

[Roadmap](../../ROADMAP.md#worker-and-messaging) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§6.6](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#66-signals) · [§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation)

**Requires** 083, 041

**Inventory** [WORK, SAVE, STEP](../../LANGUAGE.md)

## Scope

Route typed signals by execution and signal ID. Preserve accepted order across transport retries. Deliver acceptance and matching as separate Core events.

## Acceptance

Deliver approval before registration, restart and offer it twice. Observe one durable acceptance and one match. A conflicting duplicate cannot overwrite the receipt.

## Lemline reuse

Compare Lemline ListenerRepository and listener correlation with ApprovalScenario and SignalBudgetTest. Preserve ReLang admission and FIFO semantics.

Apply the [shared worker constraints](../../ROADMAP.md#worker-and-messaging) to this increment.
