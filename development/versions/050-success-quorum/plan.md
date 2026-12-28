# 050 — Select earliest successes

- [ ] Start from [handles/race](../../../conformance/handles/race/program.re). Add the [acceptance cases](README.md#acceptance) and reproduce the gap.
- [ ] With sufficient resources, exercise huge positive and negative counts on empty and duplicate-bearing lists. Verify no selection is committed for invalid counts.
- [ ] Persist original inputs, count and ordered decisions through unrelated waits. Test five successes with three slots, cancellation before refill and full traversal through a decided selection.
- [ ] Run `./gradlew conformanceJvm conformanceNative` and the new focused tests.
- [ ] Complete the [cross-component checks](../../ROADMAP.md#every-increment) and record full [verification](verification.md).
