# 108 — Coordinate children, signals and cancellation across workers

[Roadmap](../../ROADMAP.md#shared-message-driven-runtime) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§6.6](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#66-signals) · [§6.7](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#67-ownership-cancellation-and-observation) · [§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries)

**Requires** 106, 107

**Inventory** [HOST, SAVE, STEP, WORK](../../LANGUAGE.md)

## Scope

Connect parent reports, buffered signals and trusted controls to the shared loop. Establish a single ordering point for external input versus active, in-flight and parked execution positions.

## Acceptance

Deliver approval early, lose a child report acknowledgment, cancel concurrently with resumption and redeliver all messages. Reproduce the committed winner with one receipt and no resurrection.

## Consumers and references

Exercise the shared runtime through the worker and embedded harness. Extend
[WorkerChildTest](../../../relang-worker/src/test/java/com/relang/worker/WorkerChildTest.java).
Compare with Lemline's [ParentRepository](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner-parents/src/main/kotlin/com/lemline/runner/parents/ParentRepository.kt) and [ListenerRepository](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner-listeners/src/main/kotlin/com/lemline/runner/listeners/ListenerRepository.kt) under the
[reuse guidance](../076-worker-boundary/reuse.md).
