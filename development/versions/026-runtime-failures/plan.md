# 026 — Runtime-owned failures and root outcomes

- [ ] Start from [DurableWorkerTest](../../../relang-core/src/test/java/com/relang/nodes/DurableWorkerTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Test all ten sealed variants in host fixtures and both codecs. Validate unique failure IDs, required sourceId, execution and failedAt. Preserve nested metadata. Keep telemetry outside user data.
- [ ] Introduce the runtime-owned declarations and constructors, validate host ingress and classify explicit and implicit returns by their active alternative. Exercise a real failing request as well as fixtures for future producers.
- [ ] Preserve the old worker and step examples with typed host fixtures before retiring user-created failures. Reject old state missing an authentic operation ID without replacing it.
- [ ] Run `./gradlew :relang-core:test --tests '*.DurableWorkerTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
