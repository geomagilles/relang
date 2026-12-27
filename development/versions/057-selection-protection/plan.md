# 057 — Protect a winning selection

**Open decision.** Blocked on the protection boundary inside a winning earliest. Do not infer the protected set from the collected value. Record the accepted answer and recheck the pin before implementation.

- [ ] Start from [handles/race](../../../conformance/handles/race/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Obtain the exact protected set per decision. Save that set at entry and compare cancellation and correction IDs on uninterrupted and restarted runs.
- [ ] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
