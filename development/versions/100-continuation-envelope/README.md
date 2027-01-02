# 100 — Carry committed state in trusted continuation messages

[Roadmap](../../ROADMAP.md#shared-message-driven-runtime) · [Plan](plan.md) · [Evidence](verification.md)

**v0.1 specification** `c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14`

[§3.4](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#34-code-and-snapshot-compatibility) · [§9.1](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#91-atomic-boundaries) · [§9.2](https://github.com/geomagilles/relang/blob/c3a1ea94fb29c6943e72ca073bb0f0a4aa0fdf14/specs/v0.1/relang-spec-v0.1-canonique.md#92-recovery-by-operation)

**Requires** 099

**Inventory** [HOST, SAVE, STEP, WORK](../../LANGUAGE.md)

## Scope

Specify and implement a bounded, versioned internal continuation codec with the exact portable position, next input or durable work intent, execution and operation IDs, predecessor revision, module digest, captured policy and stable message identity.

## Acceptance

Move a suspended expression to a fresh JVM with the matching module and no prior execution row. Replay the same input and compare commands. Refuse wrong versions, forged external state, mismatched identities and truncated frames before dispatch.

## Consumers and references

Exercise the shared runtime through the worker and embedded harness. Extend
[EnvelopeTest](../../../relang-worker/src/test/java/com/relang/worker/EnvelopeTest.java).
Compare with Lemline's [InstanceMessage](https://github.com/lemline/lemline/blob/5164144630c6494f16c072b6743a430a709db23e/lemline-runner-common/src/main/kotlin/com/lemline/runner/common/messaging/InstanceMessage.kt) under the
[reuse guidance](../076-worker-boundary/reuse.md).
