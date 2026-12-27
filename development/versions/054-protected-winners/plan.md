# 054 — Compensate only losing paths

- [ ] Start from [handles/race](../../../conformance/handles/race/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Snapshot the winning path and protected identities atomically before cancellation. Rebuild them after a fault and prove that a shared winning operation is never undone.
- [ ] Until 057, exclude calls whose possible winning paths contain a selection. Check through aliases, helpers and erased sources before any effects. Keep full compensation and ordinary decided races usable. A failed race protects no path.
- [ ] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
