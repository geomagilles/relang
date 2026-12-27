# 016 — Nominal records and field defaults

- [ ] Start from [types/record](../../../conformance/types/record/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Resolve empty and shorthand initializers. Evaluate supplied fields once in source order then defaults in declaration order. Suspend between them and compare restored field names.
- [ ] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
