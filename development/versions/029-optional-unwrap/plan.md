# 029 — Make postfix bang unwrap an optional

- [x] Start from [handles/propagate](../../../conformance/handles/propagate/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [x] Check aliases and unions normalized to None alone. Require another alternative before allowing unwrap. Verify the typed optional panic survives restart.
- [x] Migrate propagation fixtures and guides, add a targeted diagnostic for former misuse and compare saved operand and outcome on both sides of suspension.
- [x] Recheck target grouping only after migrating former bang propagation. Test a suspended optional producer and a saved absence. Keep the failure represented as an alternative even when a successful payload is optional.
- [x] Remove the remaining failure-propagation spelling. Recheck the typed `absent!` panic and the distinct case of an optional successful result after catching failure. Verify older snapshots containing that value are either resumed by the archived build or explicitly refused before effects.
- [x] Run `./gradlew conformanceJvm` and the new focused tests. The [combined native checks](../036-positional-await/verification.md#combined-native-qualification) included `conformanceNative` after 036 merged.
- [x] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).

## Language Guide coverage

- [Unwrapping an optional](../../../relang-docs/topics/reference-optionals.md#unwrapping-an-optional) explains None-only rejection, typed absence, present values and successive member access.
- [Grouping a wait](../../../relang-docs/topics/reference-awaitables.md#grouping-a-wait) contrasts optional handles, plain handles and optional successes.
- [Failure and absence](../../../relang-docs/topics/reference-failures.md#absence-in-a-fallible-result) and [operators](../../../relang-docs/topics/reference-operators.md#waiting-and-handling-failure) distinguish a present failure from a panic during fallback.
