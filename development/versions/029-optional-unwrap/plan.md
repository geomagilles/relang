# 029 — Make postfix bang unwrap an optional

- [ ] Start from [handles/propagate](../../../conformance/handles/propagate/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Migrate propagation fixtures and guides, add a targeted diagnostic for former misuse and compare saved operand and outcome on both sides of suspension.
- [ ] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
