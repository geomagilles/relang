# 031 — Handle contracts, identity and observations

- [x] Start from [handles/inspect](../../../conformance/handles/inspect/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [x] Track source and result types at merges. Restore aliases and ordinals. Check isResolved, hasSucceeded, hasFailed, resolvedAt, value and failure as methods without submitting work.
- [x] Restore each active alternative before comparing with the original handle. Check optional presence and absence separately. No comparison changes registration, dispatch, type information or the saved source.
- [x] Run `./gradlew conformanceJvm` and the new focused tests. The [combined native checks](../036-positional-await/verification.md#combined-native-qualification) included `conformanceNative` after 036 merged.
- [x] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).

## Language Guide coverage

- [Keeping the source type](../../../relang-docs/topics/reference-awaitables.md#keeping-the-source-type) and [choosing an annotation](../../../relang-docs/topics/reference-awaitables.md#choosing-an-annotation) cover inference, erasure and invalid recovery.
- [Comparing handle identity](../../../relang-docs/topics/reference-awaitables.md#comparing-handle-identity) and [comparing a choice with a handle](../../../relang-docs/topics/reference-awaitables.md#comparing-a-choice-with-a-handle) distinguish aliases from separate creations and structural comparisons.
- [Inspecting a handle without waiting](../../../relang-docs/topics/reference-awaitables.md#inspecting-a-handle-without-waiting) covers saved observations and fresh reads.
