# 002 — Scalar tokens and decimal exponents

- [ ] Start from [primitives/minimum](../../../conformance/primitives/minimum/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Compare numeric and byte rules in ReLang.g4 with the pinned fragments. Align Literals and both constant emitters, round-trip boundary bits after restart.
- [ ] Migrate `1__0` (10 in 000) to `1_0` before tightening validation. Cover formerly split exponent + identifier pairs with a bound name. Reject the malformed number itself and keep a valid adjacent range as a control.
- [ ] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
