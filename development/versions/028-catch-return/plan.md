# 028 — Bound handlers and early return

- [x] Start from [handles/propagate](../../../conformance/handles/propagate/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [x] Carry the failure binding, chosen arm and partial return through inline frames. Exercise a multiline catch, handler chaining and a fallback object.
- [x] Migrate `(await h)!` propagation to `await h catch return` with the same enclosing return type. Test chained suspended fallbacks with the same failure ID and absence bypassing both. Keep the 000 propagation spelling working through this step.
- [x] Migrate the 011 echo fixtures to `await h catch return` inside a fallible entry before consuming an Int. Preserve the queued command order, and return the original failure instead of evaluating later arithmetic on that path.
- [x] Run `./gradlew conformanceJvm` and the new focused tests.
- [x] Repeat the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).

The [combined native checks](../036-positional-await/verification.md#combined-native-qualification)
passed after 036 merged. Handler bindings use ordinary local slots and existing return
instructions. No persisted tag, snapshot schema or compatibility rule changes.

## Language Guide coverage

- [Naming a failure](../../../relang-docs/topics/reference-failures.md#naming-a-failure) explains scope, types and the original metadata after resumption.
- [Propagating a failed wait](../../../relang-docs/topics/reference-failures.md#propagating-a-failed-wait) explains equivalent returns, inference, skipped work and incorrect operands.
- [Suspension](../../../relang-docs/topics/reference-suspension.md#waiting-for-a-backup) and [operators](../../../relang-docs/topics/reference-operators.md) explain recovery and grouping.
