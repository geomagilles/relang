# 002 — Scalar tokens and decimal exponents

- [ ] Start from [primitives/minimum](../../../conformance/primitives/minimum/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Compare numeric and byte rules in ReLang.g4 with the pinned fragments. Align Literals and both constant emitters, round-trip boundary bits after restart.
- [ ] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
