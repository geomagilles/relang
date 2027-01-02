# 105 — Reuse Lemline activity execution in the consuming worker

[Roadmap](../../ROADMAP.md#shared-message-driven-runtime) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§6.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#61-effect-boundary) · [§9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation) · [§9.3](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#93-policy-visibility)

**Requires** 102, 103, 104

**Inventory** [HOST, SAVE, STEP, WORK](../../LANGUAGE.md)

## Scope

Route committed commands to an in-process relang-runner provider by default. Publish a correlated completion or failure through the shared handoff. Require no separate action queue for ordinary local work.

Extract reusable request execution and response handling into an optional provider behind relang-runner. Keep policy, binding, credentials, command identity and uncertainty handling in ReLang.

## Acceptance

Run two sequential calls and an echo with deterministic providers in the worker process. Kill it after a payment succeeds but before confirmation. Recover by reconciling the exact original attempt and prove a single provider effect.

## Consumers and references

Exercise the shared runtime through the worker and embedded harness. Extend
[WorkerActionTest](../../../relang-worker/src/test/java/com/relang/worker/WorkerActionTest.java).

Use the [extraction plan](../099-runtime-boundary/extraction.md) and these pinned Lemline sources and fixtures.

- [DefaultActivityExecutor](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner/src/main/kotlin/com/lemline/runner/activities/DefaultActivityExecutor.kt)
- [DefaultActivityExecutorHttpTest](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner/src/test/kotlin/com/lemline/runner/activities/DefaultActivityExecutorHttpTest.kt)
