# 058 — Reconcile effects after a child timeout

**Open decision.** Blocked on responsibility for the child’s late effects. Do not reopen the parent or invent automatic rollback. Record the accepted answer and recheck the pin before implementation.

- [ ] Start from [DurableWorkerTest](../../../relang-runner/src/test/java/com/relang/nodes/DurableWorkerTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Establish which party owns reconciliation and what evidence it retains. Test a host restart after the effect and before the late report. Inspect both execution histories.
- [ ] Replace the temporary deadline restriction from 043 only after the owner of reconciliation and its durable evidence are specified. Exercise an externally effectful child whose report arrives after the parent has timed out.
- [ ] Run `./gradlew :relang-runner:test --tests '*.DurableWorkerTest'` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
