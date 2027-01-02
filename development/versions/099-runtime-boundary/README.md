# 099 — Extract the shared execution loop

[Roadmap](../../ROADMAP.md#shared-message-driven-runtime) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§6.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#61-effect-boundary)

**Requires** 088, 049

**Inventory** [HOST, SAVE, STEP, WORK](../../LANGUAGE.md)

## Scope

Move dispatch decisions around one Core step into a shared JVM runtime. Keep the existing worker operational through adapters. Separate the queue, coordination store, clock, module lookup and local runner interfaces.

## Acceptance

Drive the same scripted inputs through the existing worker entry point and an embedded test host. Compare event order, committed intents and terminal state across restart.

## Consumers and references

Exercise the shared runtime through the worker and embedded harness. Extend
[WorkerLoopTest](../../../relang-worker/src/test/java/com/relang/worker/WorkerLoopTest.java).
Compare with Lemline's [WorkflowCommandHandler](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner/src/main/kotlin/com/lemline/runner/messaging/commands/WorkflowCommandHandler.kt) under the
[reuse guidance](../076-worker-boundary/reuse.md).
