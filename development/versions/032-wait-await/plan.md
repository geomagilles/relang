# 032 — Separate direct selection from collection

- [x] Start from [StepProgramTest](../../../relang-core/src/test/java/com/relang/bytecode/StepProgramTest.java). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [x] Evaluate a prefix operand once, pass through failed acquisition and none, and restore an intermediate selection. Reject obsolete try prefixes while keeping `try(x)` valid.
- [x] Rename the old local `wait` in ExecutionSemanticsTest before reserving the word. Check right-nested prefixes, same-line `try wait`, valid `try(x)` and the equivalent return on failed acquisition.
- [x] Run `./gradlew :relang-core:test --tests '*.StepProgramTest'` and the new focused tests.
- [x] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).

The [combined native checks](../036-positional-await/verification.md#combined-native-qualification) passed after 036 merged.

## Language Guide coverage

- [Selection or collection](../../../relang-docs/topics/reference-awaitables.md#selecting-a-handle-or-reading-its-result) and [saving a selection](../../../relang-docs/topics/reference-awaitables.md#saving-a-selection) cover identity and restart.
- [Missing handles and absent replies](../../../relang-docs/topics/reference-awaitables.md#missing-handles-and-absent-replies) and [original failures](../../../relang-docs/topics/reference-awaitables.md#keeping-the-original-failure) distinguish acquisition, selection and payloads.
- [Writing the prefixes](../../../relang-docs/topics/reference-awaitables.md#writing-the-prefixes) and [grouping](../../../relang-docs/topics/reference-awaitables.md#grouping-a-wait) cover member rejection, try calls, precedence and optional unwrap.
- [Step API](../../../relang-docs/topics/reference-step.md) shows event delivery and saved selection. [Lists](../../../relang-docs/topics/reference-lists.md#predicates-and-suspension) covers predicate restrictions.
