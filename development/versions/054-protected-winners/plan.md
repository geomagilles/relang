# 054 — Compensate only losing paths

- [ ] Start from [handles/race](../../../conformance/handles/race/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Snapshot the winning path and protected identities atomically before cancellation. Rebuild them after a fault and prove that a shared winning operation is never undone.
- [ ] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
