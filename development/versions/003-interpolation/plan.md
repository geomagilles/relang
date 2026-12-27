# 003 — Checked string interpolation

- [ ] Start from [primitives/interpolation](../../../conformance/primitives/interpolation/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Share interpolation parsing to EOF and source offsets. Suspend in the second embedded expression and compare the saved prefix and effect count.
- [ ] Implement with 004 if already present, and repeat these controls when both are available. Reject `"${1@}"` even though the current Literals lexer can skip the invalid character. Report the lexer error at @, alongside separate parser and trailing-token controls.
- [ ] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
