# 004 — Located diagnostics across hosts

- [ ] Start from [diagnostics/type](../../../conformance/diagnostics/type/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Share stable code, severity, explanation, smallest range, expected and actual types or effects and ordered related locations. Test cascading suppression, wire edits and runtime locations.
- [ ] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
