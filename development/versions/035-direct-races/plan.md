# 035 — Stable winners without implicit cancellation

- [ ] Start from [handles/race](../../../conformance/handles/race/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Restore winners and ordered causes under equal clock readings. Test `await a or b catch return`, nested products and explicit withdrawal before another reply.
- [ ] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
