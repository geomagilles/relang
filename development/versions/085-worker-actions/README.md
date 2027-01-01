# 085 — Connect action runners and recover uncertain requests

[Roadmap](../../ROADMAP.md#worker-and-messaging) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§6.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#61-effect-boundary) · [§9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation) · [§9.3](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#93-policy-visibility)

**Requires** 084, 038, 039

**Inventory** [WORK, FAIL, HOST](../../LANGUAGE.md)

## Scope

Route committed action commands to relang-runner. Return correlated outcomes to the worker. Preserve attempt identity, policy, cancellation and evidence across retries.

## Acceptance

Repeat PaymentWorkerTest and HttpWorkerTest with a deterministic provider. Lose the reply after an effect, restart both processes and reconcile by operation ID before any permitted retry. A duplicate command cannot repeat the effect in the fixture.

## Lemline reuse

Evaluate Lemline CallHttpProcessor, RetryRepository and failure handling. Extract request construction and response handling where possible. Keep ReLang typed outcomes and reconciliation rules authoritative.

Apply the [shared worker constraints](../../ROADMAP.md#worker-and-messaging) to this increment.
