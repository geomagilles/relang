# 003 — Checked string interpolation

- [ ] Start from [primitives/interpolation](../../../conformance/primitives/interpolation/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Share interpolation parsing to EOF and source offsets. Suspend in the second embedded expression and compare the saved prefix and effect count.
- [ ] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
