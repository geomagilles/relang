# 055 — Preserve every corrective error

- [ ] Start from [DurableWorkerTest](../../../relang-runner/src/test/java/com/relang/nodes/DurableWorkerTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Validate one nonempty CompensationFailed per failed call. Correlate call sourceId, forward operationId, original and corrective cause IDs, even on a list receiver. Restore cached outcomes.
- [ ] Run two handlers returning three distinct corrections each with a limit of two. Restore the two groups independently, irrespective of the forward cap. Warn on a known join through a helper or singleton list and keep the program valid. Exercise correction errors after a nested traversal exits.
- [ ] Repeat the 053 reverse-failure trace mixing single and list handlers. Verify repeated forward IDs and ordered errors within one handler as well as between handlers.
- [ ] Persist a completed empty correction list across a crash while another handler still waits. A repeated call through an alias must reuse the completion without invoking the empty handler again.
- [ ] Run `./gradlew :relang-runner:test --tests '*.DurableWorkerTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
