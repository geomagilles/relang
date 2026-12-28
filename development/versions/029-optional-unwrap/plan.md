# 029 — Make postfix bang unwrap an optional

- [ ] Start from [handles/propagate](../../../conformance/handles/propagate/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Check aliases and unions normalized to None alone. Require another alternative before allowing unwrap. Verify the typed optional panic survives restart.
- [ ] Migrate propagation fixtures and guides, add a targeted diagnostic for former misuse and compare saved operand and outcome on both sides of suspension.
- [ ] Recheck target grouping only after migrating former bang propagation. Test a suspended optional producer and a saved absence. Keep the failure represented as an alternative even when a successful payload is optional.
- [ ] Remove the remaining failure-propagation spelling. Recheck the typed `absent!` panic and the distinct case of an optional successful result after catching failure. Verify older snapshots containing that value are either resumed by the archived build or explicitly refused before effects.
- [ ] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
