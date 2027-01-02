# 106 — Park waits and delayed retries in coordination storage

[Roadmap](../../ROADMAP.md#shared-message-driven-runtime) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§6.5](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#65-timers-and-deadlines) · [§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§9.3](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#93-policy-visibility)

**Requires** 105

**Inventory** [HOST, SAVE, STEP, WORK](../../LANGUAGE.md)

## Scope

Adapt WorkerTimers and retry scheduling to park the authoritative continuation only when waiting requires it. Dispatch already eligible work through the normal message cycle.

## Acceptance

A due timer emits one explicit TimerFired without inserting a future wait. A delayed retry survives host loss, wakes on another host at the original deadline and retains the command key.

## Consumers and references

Exercise the shared runtime through the worker and embedded harness. Extend
[WorkerTimerTest](../../../relang-worker/src/test/java/com/relang/worker/WorkerTimerTest.java).
Compare with Lemline's [WaitRepository](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner-waits/src/main/kotlin/com/lemline/runner/waits/WaitRepository.kt) and [RetryRepository](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner-retries/src/main/kotlin/com/lemline/runner/retries/RetryRepository.kt) under the
[reuse guidance](../076-worker-boundary/reuse.md).
