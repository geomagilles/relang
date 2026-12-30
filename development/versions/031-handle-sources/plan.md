# 031 — Handle contracts, identity and observations

- [ ] Start from [handles/inspect](../../../conformance/handles/inspect/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] Track source and result types at merges. Restore aliases and ordinals. Check isResolved, hasSucceeded, hasFailed, resolvedAt, value and failure as methods without submitting work.
- [ ] Restore each active alternative before comparing with the original handle. Check optional presence and absence separately. No comparison changes registration, dispatch, type information or the saved source.
- [ ] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
